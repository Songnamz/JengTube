package xyz.jeng.jengtube.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.text.HtmlCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.best
import xyz.jeng.jengtube.data.db.ErrorLogDao
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.data.db.FallbackVideo
import xyz.jeng.jengtube.data.db.FallbackVideoDao
import xyz.jeng.jengtube.data.db.WatchHistoryDao
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.data.toVideoItems
import xyz.jeng.jengtube.data.videoIdOf
import xyz.jeng.jengtube.player.web.WebPlayer
import xyz.jeng.jengtube.download.Downloads
import xyz.jeng.jengtube.sponsor.SkipSegment
import xyz.jeng.jengtube.sponsor.SponsorBlock

data class VideoDetails(
    val title: String,
    val channelName: String,
    val channelUrl: String?,
    val channelAvatarUrl: String?,
    val subscriberCount: Long,
    val viewCount: Long,
    val likeCount: Long,
    val uploadedText: String?,
    val description: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val isLive: Boolean,
    val related: List<VideoItem>,
    val chapters: List<Chapter> = emptyList(),
    val storyboard: Storyboard? = null,
)

data class Chapter(val title: String, val startMs: Long, val thumbnailUrl: String?)

/**
 * YouTube's preview frames: sprite pages of [perRow] x [perColumn] frames of [frameWidth] x
 * [frameHeight] px, one frame every [msPerFrame].
 */
data class Storyboard(
    val pageUrls: List<String>,
    val frameWidth: Int,
    val frameHeight: Int,
    val frameCount: Int,
    val msPerFrame: Int,
    val perRow: Int,
    val perColumn: Int,
) {
    /** The sprite page and the frame's top-left corner in it, for [positionMs]. */
    fun frameAt(positionMs: Long): Triple<String, Int, Int>? {
        if (frameCount <= 0) return null
        val index = (positionMs / msPerFrame).toInt().coerceIn(0, frameCount - 1)
        val perPage = perRow * perColumn
        val page = index / perPage
        val url = pageUrls.getOrNull(page) ?: return null
        val inPage = index % perPage
        return Triple(url, (inPage % perRow) * frameWidth, (inPage / perRow) * frameHeight)
    }
}

enum class PlayerMode { NATIVE, WEB }

data class PlaybackUiState(
    val url: String? = null,
    val videoId: String? = null,
    /** Shown while loading, from the card that was tapped. */
    val preview: VideoItem? = null,
    val details: VideoDetails? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val mode: PlayerMode = PlayerMode.NATIVE,
    /** Why the web player is in use (null if chosen from the saved list). */
    val webReason: String? = null,
    val qualities: List<QualityOption> = emptyList(),
    val selectedQuality: QualityOption? = null,
    val captions: List<CaptionOption> = emptyList(),
    val selectedCaption: CaptionOption? = null,
    val speed: Float = 1f,
    /** What plays next (autoplay, "next" button). */
    val upNext: VideoItem? = null,
    /** Videos the user chose with "Play next" / "Add to queue"; they play before the related ones. */
    val queue: List<VideoItem> = emptyList(),
    val autoplay: Boolean = true,
    /** Repeat the current video (off again for the next video). */
    val loop: Boolean = false,
    val hasPrevious: Boolean = false,
    /** True while the full video screen is shown (false = mini player). */
    val expanded: Boolean = false,
    /** SponsorBlock parts of this video (shown on the seek bar). */
    val segments: List<SkipSegment> = emptyList(),
    /** Just skipped automatically: "Skipped sponsor · Undo". */
    val skipNotice: SkipSegment? = null,
    /** Playing a part that isn't skipped automatically: offer a Skip button. */
    val activeSegment: SkipSegment? = null,
    /** Playing a downloaded file. */
    val offline: Boolean = false,
    /** Playing a downloaded audio file (no picture: show the thumbnail). */
    val offlineAudio: Boolean = false,
) {
    val hasVideo get() = url != null
    val isWeb get() = mode == PlayerMode.WEB
    val title get() = details?.title ?: preview?.title.orEmpty()
    val channelName get() = details?.channelName ?: preview?.channelName.orEmpty()
    val thumbnailUrl get() = details?.thumbnailUrl ?: preview?.thumbnailUrl
}

/** Playback meant to run but not running this long counts as a stall worth reporting. */
private const val STALL_SECONDS = 6

/** A stall's log is saved this long after it's noticed, so it also shows what happened next. */
private const val STALL_SAVE_DELAY_MS = 20_000L

/** The web player loading this long while meant to play counts as stuck. */
private const val WEB_STUCK_SECONDS = 20

/**
 * Owns the app-wide players and everything about the current video. Lives as long as the
 * process, so playback survives the activity going away (background play / PiP).
 *
 * Two engines: the native ExoPlayer (NewPipeExtractor streams) and, when that fails, the
 * YouTube web page in a WebView ([WebPlayer]). The MediaSession always points at the active one.
 * All methods must be called on the main thread.
 */
class PlaybackController(
    private val context: Context,
    private val repo: YoutubeRepository,
    private val settings: SettingsRepository,
    private val watchHistory: WatchHistoryDao,
    private val errorLog: ErrorLogDao,
    private val fallbacks: FallbackVideoDao,
    private val downloads: Downloads,
    private val sponsorBlock: () -> SponsorBlock,
) {
    // Declared first: the call watcher started in init may use them right away.
    private val callLog = mutableListOf<String>()
    /** Seconds in a row that playback was meant to run but didn't. */
    private var stalledSeconds = 0
    /** Playback really stopped since the last diagnostics were saved: only then are they worth a report. */
    private var playbackProblem = false
    private var stallSaveJob: Job? = null
    /** Seconds in a row that the web player was meant to play but stayed loading. */
    private var webStuckSeconds = 0
    /** Recoveries tried for the current video's stuck web player (see [recoverStuckWeb]). */
    private var webRecoveries = 0
    /** The video whose native stream links were already refreshed once after a 403. */
    private var nativeRefreshedFor: String? = null
    // Where the app's window is, for the diagnostics (kept from [onWindowChanged]).
    private var inPip = false
    private var inBackground = false
    private val diagTime = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var watchdogJob: Job? = null
    private var currentInfo: StreamInfo? = null
    private var session: MediaSession? = null

    // Queue: videos played before (for "previous") and recently played IDs (so autoplay doesn't loop).
    private val backStack = ArrayDeque<VideoItem>()
    private val recentIds = ArrayDeque<String>()
    private var autoplay = true
    private var sponsorEnabled = true
    private var sponsorSkip: Set<String> = SponsorBlock.DEFAULT_SKIP
    private val skippedSegments = HashSet<String>()
    private var noticeJob: Job? = null

    init {
        scope.launch {
            settings.settings.collect { s ->
                autoplay = s.autoplay
                sponsorEnabled = s.sponsorBlock
                sponsorSkip = s.sponsorSkip
                _state.update { it.copy(autoplay = s.autoplay) }
            }
        }
        scope.launch {
            while (isActive) {
                delay(300)
                checkSegments()
            }
        }
    }

    val player: ExoPlayer by lazy { createPlayer() }
    val web: WebPlayer by lazy {
        WebPlayer(
            context,
            onPageVideoChanged = { onWebPageMovedOn() },
            onDebug = { message -> diag(message) },
        ).also { w ->
            w.player.onCommand = { diag(it) }
            w.player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && _state.value.isWeb) onVideoEnded()
                }
            })
        }
    }

    // What the MediaSession sees: the engines plus previous/next.
    private val nativeSessionPlayer by lazy { QueuePlayer(player, ::playNextLater, ::playPreviousLater) }
    private val webSessionPlayer by lazy { QueuePlayer(web.player, ::playNextLater, ::playPreviousLater) }

    /** The player currently making sound: what the UI, notification and lock screen control. */
    val activePlayer: Player get() = if (_state.value.isWeb) web.player else player

    private fun createPlayer(): ExoPlayer {
        val exo = ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val message = "${error.errorCodeName}: ${rootMessage(error)}"
                if (_state.value.isWeb) return
                // A 403 usually means the stream links went stale (they expire, or YouTube stops
                // accepting them mid-video). Fetch fresh links once and carry on where it stopped
                // before giving up on the native player for this video.
                val s = _state.value
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && !s.offline &&
                    s.videoId != null && s.url != null && nativeRefreshedFor != s.videoId
                ) {
                    nativeRefreshedFor = s.videoId
                    diag("native player got $message: fetching fresh stream links")
                    savePosition()
                    loadJob?.cancel()
                    _state.update { it.copy(loading = true, error = null) }
                    loadJob = scope.launch { loadNative(s.url, s.videoId) }
                    return
                }
                logError("playback", error, message)
                if (_state.value.offline) {
                    _state.update { it.copy(error = "The downloaded file couldn't play: $message", loading = false) }
                    return
                }
                if (_state.value.videoId != null) {
                    // Remember videos YouTube refuses to serve us (HTTP 403 etc.).
                    val remember = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                    fallbackToWeb(reason = message, remember = remember)
                } else {
                    _state.update { it.copy(error = message, loading = false) }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) watchdogJob?.cancel()
                if (!isPlaying) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) watchdogJob?.cancel()
                if (playbackState == Player.STATE_ENDED) {
                    savePosition(finished = true)
                    if (!_state.value.isWeb) onVideoEnded()
                }
            }
        })

        // During a phone call Android denies audio focus, which keeps ExoPlayer paused even when
        // you press play. While a call is active, stop asking for focus so playing is allowed.
        scope.launch {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            var inCall = false
            var snapshotCounter = 0
            while (isActive) {
                val nowInCall = audioManager.mode == android.media.AudioManager.MODE_IN_CALL ||
                    audioManager.mode == android.media.AudioManager.MODE_IN_COMMUNICATION
                if (++snapshotCounter % 5 == 0 && (inCall || activePlayer.playWhenReady)) {
                    diag("app: mode=${audioManager.mode} web=${_state.value.isWeb} playWhenReady=${activePlayer.playWhenReady} isPlaying=${activePlayer.isPlaying} state=${activePlayer.playbackState}")
                }
                val p = activePlayer
                val s = _state.value
                if (s.hasVideo && !s.loading && s.error == null && p.playWhenReady && !p.isPlaying &&
                    p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
                ) {
                    if (++stalledSeconds == STALL_SECONDS) {
                        playbackProblem = true
                        val where = windowContext()
                        diag("stalled: meant to play but not playing for $STALL_SECONDS s ($where, state=${p.playbackState})")
                        // Save once what follows has been recorded too, labelled with where it happened
                        // (it used to wait for the next PiP exit and was reported as a PiP problem).
                        if (stallSaveJob?.isActive != true) stallSaveJob = scope.launch {
                            delay(STALL_SAVE_DELAY_MS)
                            saveDiagnostics("stall-diagnostics", "Playback stalled $where")
                        }
                    }
                } else {
                    stalledSeconds = 0
                }
                // The web page sometimes never gets as far as a video (seen: 70 s of loading until
                // the user minimized). Reload it, then try the native player once more.
                if (s.isWeb && s.hasVideo && s.error == null && web.player.playWhenReady &&
                    web.player.playbackState == Player.STATE_BUFFERING
                ) {
                    if (++webStuckSeconds == WEB_STUCK_SECONDS) {
                        webStuckSeconds = 0
                        recoverStuckWeb()
                    }
                } else {
                    webStuckSeconds = 0
                }
                if (nowInCall != inCall) {
                    inCall = nowInCall
                    if (inCall) {
                        diag("call started (mode=${audioManager.mode}, web=${_state.value.isWeb}, playing=${activePlayer.isPlaying})")
                    } else {
                        diag("call ended")
                        saveDiagnostics("call-diagnostics", "What happened to playback during the call")
                    }
                    // Pause when the call starts (as usual); you can press play during the call.
                    if (inCall) {
                        exo.pause()
                        if (_state.value.isWeb) web.player.pause()
                    }
                    exo.setAudioAttributes(exo.audioAttributes, /* handleAudioFocus = */ !inCall)
                    // Web player: Android keeps pausing the page during a call; undo pauses you didn't make.
                    web.keepPlaying = inCall
                }
                delay(1_000)
            }
        }

        // Periodically persist the resume position.
        scope.launch {
            while (isActive) {
                delay(10_000)
                if (_state.value.hasVideo && activePlayer.isPlaying) savePosition()
            }
        }
        return exo
    }

    /** Called by [PlaybackService]: the session follows whichever engine is active. */
    fun attachSession(newSession: MediaSession?) {
        session = newSession
        syncSessionPlayer()
    }

    private fun syncSessionPlayer() {
        val s = session ?: return
        val target: Player = if (_state.value.isWeb) webSessionPlayer else nativeSessionPlayer
        if (s.player !== target) s.player = target
    }

    fun setExpanded(expanded: Boolean) {
        _state.update { it.copy(expanded = expanded) }
        onWindowChanged(if (expanded) "expanded" else "minimized")
    }

    // Call diagnostics: what happened to playback during a phone call, written to the error log
    // as one "call-diagnostics" entry when the call ends.

    /** Always-on rolling log of playback events (last 300), saved at moments worth looking at. */
    fun diag(message: String) {
        callLog += diagTime.format(java.util.Date()) + "  " + message
        while (callLog.size > 300) callLog.removeAt(0)
    }

    /**
     * Saves the rolling log to the Error log (and so to error reports), but only when playback really
     * stalled since the last save. A normal minimize/PiP/call just keeps rolling: those logs used to be
     * saved every time and showed up as errors even though everything played fine.
     */
    fun saveDiagnostics(stage: String, message: String) {
        if (callLog.isEmpty() || !playbackProblem) return
        playbackProblem = false
        val text = callLog.joinToString("\n")
        callLog.clear()
        scope.launch {
            errorLog.insert(
                ErrorLogEntry(
                    time = System.currentTimeMillis(),
                    videoUrl = _state.value.url,
                    stage = stage,
                    message = message,
                    stackTrace = text,
                )
            )
        }
    }

    /** Minimize/expand, PiP and going to the background can make the web page pause by itself. */
    fun onWindowChanged(reason: String = "") {
        if (reason.isNotEmpty()) diag("window: $reason")
        when (reason) {
            "entered PiP" -> inPip = true
            "left PiP" -> inPip = false
            "app went to background" -> inBackground = true
            "app came to foreground" -> inBackground = false
        }
        if (_state.value.isWeb) web.holdPlaying(8_000)
    }

    /** E.g. "in PiP, web player" or "on screen, mini player, native player". */
    private fun windowContext(): String {
        val s = _state.value
        val window = when {
            inPip -> "in PiP"
            inBackground -> "in the background"
            else -> "on screen, " + if (s.expanded) "full player" else "mini player"
        }
        return window + ", " + if (s.isWeb) "web player" else "native player"
    }

    /** The web player stayed loading for [WEB_STUCK_SECONDS]: reload the page, then try native once. */
    private fun recoverStuckWeb() {
        val s = _state.value
        val videoId = s.videoId ?: return
        playbackProblem = true
        webRecoveries++
        when (webRecoveries) {
            1 -> {
                diag("web player stuck loading for $WEB_STUCK_SECONDS s (${windowContext()}): reloading the page")
                web.load(videoId, web.player.currentPosition / 1000, currentMetadata())
            }
            2 -> {
                diag("web player still stuck after reloading: trying the native player again")
                tryNative()
            }
            else -> diag("web player stuck again (recovery already tried for this video)")
        }
        if (stallSaveJob?.isActive != true) stallSaveJob = scope.launch {
            delay(STALL_SAVE_DELAY_MS)
            saveDiagnostics("stall-diagnostics", "Web player stuck loading ${windowContext()}")
        }
    }

    /** [preferAudio]: play the downloaded audio file of this video rather than the downloaded video. */
    fun play(url: String, preview: VideoItem? = null, rememberCurrent: Boolean = true, expand: Boolean = true, preferAudio: Boolean = false) {
        val videoId = videoIdOf(url)
        val current = _state.value
        if (videoId != null && videoId == current.videoId && current.error == null && current.offlineAudio == preferAudio) {
            if (expand) setExpanded(true)
            // A shared link to the video already playing: jump to its time.
            startTimeOf(url)?.let { activePlayer.seekTo(it) }
            if (!activePlayer.isPlaying) activePlayer.play()
            return
        }
        savePosition()
        if (rememberCurrent) currentAsItem()?.let { item ->
            backStack.addLast(item)
            while (backStack.size > 50) backStack.removeFirst()
        }
        videoId?.let { id ->
            recentIds.remove(id)
            recentIds.addLast(id)
            while (recentIds.size > 40) recentIds.removeFirst()
        }
        resetEngines()
        webRecoveries = 0
        webStuckSeconds = 0
        nativeRefreshedFor = null
        linkStartMs = startTimeOf(url)
        _state.value = PlaybackUiState(
            url = url,
            videoId = videoId,
            preview = preview,
            loading = true,
            expanded = if (expand) true else current.expanded,
            speed = current.speed,
            autoplay = autoplay,
            hasPrevious = backStack.isNotEmpty(),
            queue = current.queue.filter { it.id != videoId },
            upNext = current.queue.firstOrNull { it.id != videoId },
        )
        skippedSegments.clear()
        noticeJob?.cancel()
        loadSegments(videoId)
        // Loop is per video, like on YouTube.
        player.repeatMode = Player.REPEAT_MODE_OFF
        web.loop = false
        syncSessionPlayer()
        startService()

        loadJob = scope.launch {
            val local = videoId?.let { downloads.localUri(it, preferAudio) }
            if (local != null) {
                loadOffline(local, videoId!!, url)
            } else if (videoId != null && fallbacks.contains(videoId)) {
                startWeb(reason = null)
            } else {
                loadNative(url, videoId)
            }
        }
    }

    /** A downloaded video: plays from the phone; details (comments, Up next) load if online. */
    private suspend fun loadOffline(file: Uri, videoId: String, url: String) {
        val entry = downloads.entry(videoId)
        val minimal = VideoDetails(
            title = entry?.title ?: _state.value.title,
            channelName = entry?.channelName ?: _state.value.channelName,
            channelUrl = _state.value.preview?.channelUrl,
            channelAvatarUrl = _state.value.preview?.channelAvatarUrl,
            subscriberCount = -1,
            viewCount = -1,
            likeCount = -1,
            uploadedText = null,
            description = "",
            thumbnailUrl = entry?.thumbnailUrl ?: _state.value.thumbnailUrl,
            durationSeconds = entry?.durationSeconds ?: 0,
            isLive = false,
            related = emptyList(),
        )
        val audioOnly = file.toString().startsWith("content://") || file.path.orEmpty().endsWith(".m4a")
        _state.update { it.copy(details = minimal, offline = true, offlineAudio = audioOnly) }
        val resumeAt = resumePositionMs(videoId, minimal.durationSeconds, false)
        val item = androidx.media3.common.MediaItem.Builder()
            .setUri(file)
            .setMediaId(videoId)
            .setMediaMetadata(currentMetadata())
            .build()
        player.setMediaItem(item, resumeAt)
        player.prepare()
        player.playWhenReady = true
        player.playbackParameters = PlaybackParameters(_state.value.speed)
        _state.update { it.copy(loading = false) }
        recordHistory(videoId, url, resumeAt)
        try {
            val info = repo.streamInfo(url)
            if (_state.value.videoId == videoId) {
                currentInfo = info
                _state.update { it.copy(details = info.toDetails()) }
                updateUpNext()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Offline: the saved title and picture are enough.
        }
    }

    // ---- SponsorBlock ----

    private fun loadSegments(videoId: String?) {
        if (videoId == null || !sponsorEnabled) return
        scope.launch {
            val segments = try {
                sponsorBlock().segments(videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
            if (_state.value.videoId == videoId) _state.update { it.copy(segments = segments) }
        }
    }

    /** Runs a few times a second: skips marked parts, or offers a Skip button. */
    private fun checkSegments() {
        val s = _state.value
        if (!s.hasVideo || s.loading || s.segments.isEmpty() || !sponsorEnabled) {
            if (s.activeSegment != null) _state.update { it.copy(activeSegment = null) }
            return
        }
        val p = activePlayer
        val position = p.currentPosition
        val inside = s.segments.firstOrNull { position >= it.startMs && position < it.endMs - 300 }
        if (inside != null && p.isPlaying && inside.category in sponsorSkip && inside.uuid !in skippedSegments) {
            skippedSegments += inside.uuid
            p.seekTo(inside.endMs)
            _state.update { it.copy(skipNotice = inside, activeSegment = null) }
            noticeJob?.cancel()
            noticeJob = scope.launch {
                delay(5_000)
                _state.update { it.copy(skipNotice = null) }
            }
            return
        }
        val offer = inside?.takeIf { it.category !in sponsorSkip || it.uuid in skippedSegments }
        if (offer != s.activeSegment) _state.update { it.copy(activeSegment = offer) }
    }

    /** "Skip" button for a part that isn't skipped automatically. */
    fun skipSegment(segment: SkipSegment) {
        skippedSegments += segment.uuid
        activePlayer.seekTo(segment.endMs)
        _state.update { it.copy(activeSegment = null) }
    }

    /** "Undo" after an automatic skip: back to where the part starts (it won't be skipped again). */
    fun undoSkip() {
        val segment = _state.value.skipNotice ?: return
        noticeJob?.cancel()
        activePlayer.seekTo(segment.startMs)
        _state.update { it.copy(skipNotice = null) }
    }

    fun dismissSkipNotice() {
        noticeJob?.cancel()
        _state.update { it.copy(skipNotice = null) }
    }

    /** Jump to a point of the video (chapters). */
    fun seekTo(positionMs: Long) {
        activePlayer.seekTo(positionMs)
        if (!activePlayer.playWhenReady) activePlayer.play()
    }

    // ---- Downloads ----

    fun downloadOptions() = downloads.options(currentInfo)

    fun download(quality: String) {
        val s = _state.value
        val url = s.url ?: return
        downloads.enqueue(
            url = url,
            title = s.title,
            channelName = s.channelName,
            thumbnailUrl = s.thumbnailUrl,
            durationSeconds = s.details?.durationSeconds ?: s.preview?.durationSeconds ?: 0,
            quality = quality,
        )
        scope.launch { settings.setDownloadQuality(quality) }
    }

    private suspend fun loadNative(url: String, videoId: String?) {
        try {
            val info = repo.streamInfo(url)
            currentInfo = info
            val details = info.toDetails()
            val qualities = StreamSelector.qualityOptions(info)
            val quality = StreamSelector.defaultQuality(qualities, settings.current().defaultQuality)
            val captions = StreamSelector.captionOptions(info)
            _state.update {
                it.copy(details = details, qualities = qualities, selectedQuality = quality, captions = captions)
            }
            updateUpNext()

            val resumeAt = resumePositionMs(videoId, details.durationSeconds, details.isLive)
            val source = withContext(Dispatchers.IO) {
                MediaSourceBuilder.build(info, quality?.stream, StreamSelector.bestAudio(info), captions, info.toMetadata())
            }
            player.setMediaSource(source, resumeAt)
            player.prepare()
            player.playWhenReady = true
            player.playbackParameters = PlaybackParameters(_state.value.speed)
            applyCaption(null)
            _state.update { it.copy(loading = false) }
            startWatchdog(videoId)
            recordHistory(videoId, url, resumeAt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val message = rootMessage(e)
            logError("extraction", e, message)
            if (videoId != null) {
                fallbackToWeb(reason = message, remember = true)
            } else {
                _state.update { it.copy(loading = false, error = message) }
            }
        }
    }

    /** If the native player hasn't started after 8 s, switch to the web player for this play. */
    private fun startWatchdog(videoId: String?) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            delay(8_000)
            val s = _state.value
            if (!s.isWeb && s.videoId == videoId && !player.isPlaying && player.playbackState != Player.STATE_READY) {
                fallbackToWeb(reason = "The native player didn't start within 8 seconds", remember = false)
            }
        }
    }

    /** Switches the current video to the web player. */
    fun fallbackToWeb(reason: String?, remember: Boolean) {
        val videoId = _state.value.videoId ?: return
        if (_state.value.isWeb) return
        if (remember) scope.launch { fallbacks.add(FallbackVideo(videoId, System.currentTimeMillis(), reason)) }
        scope.launch { if (_state.value.videoId == videoId) startWeb(reason) }
    }

    private suspend fun startWeb(reason: String?) {
        val s = _state.value
        val videoId = s.videoId ?: return
        watchdogJob?.cancel()
        diag("switched to the web player: ${reason ?: "this video plays on the web player (remembered)"}")
        webStuckSeconds = 0
        val nativePosition = if (player.playbackState == Player.STATE_READY) player.currentPosition else 0L
        player.stop()
        player.clearMediaItems()
        _state.update { it.copy(mode = PlayerMode.WEB, webReason = reason, error = null, loading = false) }
        syncSessionPlayer()

        val resumeAt = nativePosition.takeIf { it > 0 }
            ?: resumePositionMs(videoId, s.details?.durationSeconds ?: s.preview?.durationSeconds ?: 0, false)
        web.load(videoId, resumeAt / 1000, currentMetadata())
        web.player.playbackParameters = PlaybackParameters(_state.value.speed)
        if (_state.value.details == null) loadWebDetails(videoId, s.url)
        recordHistory(videoId, s.url ?: return, resumeAt)
    }

    /** From the web player: try NewPipe again and forget this video's fallback entry. */
    fun tryNative() {
        val s = _state.value
        val url = s.url ?: return
        val videoId = s.videoId
        loadJob?.cancel()
        web.stop()
        diag("back to the native player")
        _state.update { it.copy(mode = PlayerMode.NATIVE, webReason = null, loading = true, error = null) }
        syncSessionPlayer()
        loadJob = scope.launch {
            if (videoId != null) fallbacks.remove(videoId)
            loadNative(url, videoId)
        }
    }

    /**
     * Title and "Up next" list for the web player. Tries the normal video info first, then
     * YouTube's mix for the video, which usually still works when playback extraction doesn't.
     */
    /** The web page's title, once YouTube has filled it in (for videos opened from a link). */
    private suspend fun awaitPageTitle(videoId: String): String? {
        repeat(30) {
            if (_state.value.videoId != videoId) return null
            web.pageTitle?.let { return it }
            delay(500)
        }
        return null
    }

    private fun loadWebDetails(videoId: String, url: String?) {
        scope.launch {
            val fromInfo: VideoDetails? = try {
                url?.let { repo.streamInfo(it).toDetails() }
            } catch (_: Throwable) {
                null
            }
            val details: VideoDetails? = fromInfo ?: try {
                val preview = _state.value.preview
                val mix = try {
                    repo.mix(videoId)
                } catch (e: Throwable) {
                    // Some videos have no mix ("Could not get playlistData"): search by title instead.
                    emptyList()
                }
                val self = mix.firstOrNull { it.id == videoId }
                val title = self?.title ?: preview?.title?.takeIf { it.isNotBlank() } ?: awaitPageTitle(videoId)
                val related = mix.filterNot { it.id == videoId }.ifEmpty {
                    if (title.isNullOrBlank()) {
                        emptyList()
                    } else {
                        try {
                            repo.search(title).items.filterNot { it.id == videoId }
                        } catch (e: Throwable) {
                            logError("related", e, rootMessage(e))
                            emptyList()
                        }
                    }
                }
                VideoDetails(
                    title = title.orEmpty(),
                    channelName = self?.channelName ?: preview?.channelName.orEmpty(),
                    channelUrl = self?.channelUrl,
                    channelAvatarUrl = self?.channelAvatarUrl ?: preview?.channelAvatarUrl,
                    subscriberCount = -1,
                    viewCount = self?.viewCount ?: preview?.viewCount ?: -1,
                    likeCount = -1,
                    uploadedText = self?.uploadedText ?: preview?.uploadedText,
                    description = "",
                    thumbnailUrl = self?.thumbnailUrl ?: preview?.thumbnailUrl,
                    durationSeconds = self?.durationSeconds ?: preview?.durationSeconds ?: 0,
                    isLive = false,
                    related = related,
                )
            } catch (e: Throwable) {
                logError("related", e, rootMessage(e))
                null
            }
            if (details != null && _state.value.videoId == videoId) {
                _state.update { it.copy(details = details) }
                updateUpNext()
            }
        }
    }

    // ---- Queue ----

    private fun currentAsItem(): VideoItem? {
        val s = _state.value
        val url = s.url ?: return null
        val id = s.videoId ?: return null
        return VideoItem(
            url = url,
            id = id,
            title = s.title,
            thumbnailUrl = s.thumbnailUrl,
            channelName = s.channelName,
            channelUrl = s.details?.channelUrl,
            channelAvatarUrl = s.details?.channelAvatarUrl ?: s.preview?.channelAvatarUrl,
            viewCount = s.details?.viewCount ?: s.preview?.viewCount ?: -1,
            durationSeconds = s.details?.durationSeconds ?: s.preview?.durationSeconds ?: 0,
            uploadedText = s.details?.uploadedText ?: s.preview?.uploadedText,
            isLive = s.details?.isLive ?: false,
        )
    }

    /** The first queued video, else the first related video that wasn't played recently. */
    /** Kept out of autoplay: videos marked "Not interested" and channels you don't want (set by AppContainer). */
    var allows: (VideoItem) -> Boolean = { true }

    private fun updateUpNext() {
        _state.update { s ->
            val related = s.details?.related.orEmpty().filter(allows)
            val next = s.queue.firstOrNull()
                ?: related.firstOrNull { it.id !in recentIds && !it.isLive }
                ?: related.firstOrNull { !it.isLive }
            s.copy(upNext = next)
        }
    }

    /** Puts [item] at the front of the queue. Starts it right away if nothing is playing. */
    fun queueNext(item: VideoItem) {
        if (_state.value.videoId == null) { play(item.url, item); return }
        if (item.id == _state.value.videoId) return
        _state.update { s -> s.copy(queue = listOf(item) + s.queue.filter { it.id != item.id }) }
        updateUpNext()
    }

    /** Adds [item] to the end of the queue. Starts it right away if nothing is playing. */
    fun addToQueue(item: VideoItem) {
        if (_state.value.videoId == null) { play(item.url, item); return }
        if (item.id == _state.value.videoId) return
        _state.update { s -> s.copy(queue = s.queue.filter { it.id != item.id } + item) }
        updateUpNext()
    }

    /** Plays [items] in order (or shuffled): the first now, the rest as the queue. */
    fun playAll(items: List<VideoItem>, shuffle: Boolean, preferAudio: Boolean = false) {
        val list = (if (shuffle) items.shuffled() else items).distinctBy { it.id }
        val first = list.firstOrNull() ?: return
        play(first.url, first, preferAudio = preferAudio)
        _state.update { it.copy(queue = list.drop(1)) }
        updateUpNext()
    }

    fun removeFromQueue(item: VideoItem) {
        _state.update { s -> s.copy(queue = s.queue.filter { it.id != item.id }) }
        updateUpNext()
    }

    fun moveInQueue(item: VideoItem, delta: Int) {
        _state.update { s ->
            val list = s.queue.toMutableList()
            val from = list.indexOfFirst { it.id == item.id }
            val to = from + delta
            if (from < 0 || to !in list.indices) return@update s
            list.add(to, list.removeAt(from))
            s.copy(queue = list)
        }
        updateUpNext()
    }

    fun clearQueue() {
        _state.update { it.copy(queue = emptyList()) }
        updateUpNext()
    }

    fun setAutoplay(enabled: Boolean) {
        scope.launch { settings.setAutoplay(enabled) }
    }

    private fun onVideoEnded() {
        if (_state.value.loop) {
            // Native loops by itself (repeat mode); the web player may still report an end.
            activePlayer.seekTo(0)
            activePlayer.play()
            return
        }
        if (!autoplay && _state.value.queue.isEmpty()) return // the queue plays even with autoplay off
        val endedId = _state.value.videoId
        scope.launch {
            delay(1_500) // a short pause between videos
            if (_state.value.videoId == endedId) playNext()
        }
    }

    /** YouTube's page started its own next video: replace it with ours (or stop if autoplay is off). */
    private fun onWebPageMovedOn() {
        val s = _state.value
        if (!s.isWeb) return
        when {
            s.loop && s.videoId != null -> web.load(s.videoId, 0, currentMetadata()) // back to the same video
            autoplay || s.queue.isNotEmpty() -> playNext()
            else -> web.player.pause()
        }
    }

    fun playNext() {
        val next = _state.value.upNext ?: return
        play(next.url, next, rememberCurrent = true, expand = false)
    }

    fun playPrevious() {
        val previous = backStack.removeLastOrNull()
        if (previous == null) {
            activePlayer.seekTo(0)
            return
        }
        play(previous.url, previous, rememberCurrent = false, expand = false)
    }

    // Called from inside the MediaSession player: switch videos on the next main-loop pass.
    private fun playNextLater() {
        scope.launch { playNext() }
    }

    private fun playPreviousLater() {
        scope.launch { playPrevious() }
    }

    fun retry() {
        val s = _state.value
        val url = s.url ?: return
        _state.update { it.copy(videoId = null) } // force a full reload with fresh stream URLs
        play(url, s.preview, rememberCurrent = false)
    }

    fun selectQuality(option: QualityOption) {
        val info = currentInfo ?: return
        if (option == _state.value.selectedQuality || _state.value.isWeb) return
        val position = player.currentPosition
        val wasPlaying = player.playWhenReady
        _state.update { it.copy(selectedQuality = option) }
        scope.launch {
            try {
                val source = withContext(Dispatchers.IO) {
                    MediaSourceBuilder.build(
                        info, option.stream, StreamSelector.bestAudio(info), _state.value.captions, info.toMetadata()
                    )
                }
                player.setMediaSource(source, position)
                player.prepare()
                player.playWhenReady = wasPlaying
                applyCaption(_state.value.selectedCaption)
            } catch (e: Throwable) {
                logError("quality", e, rootMessage(e))
            }
        }
    }

    fun setLoop(on: Boolean) {
        _state.update { it.copy(loop = on) }
        player.repeatMode = if (on) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        web.loop = on
    }

    fun setSpeed(speed: Float) {
        _state.update { it.copy(speed = speed) }
        activePlayer.playbackParameters = PlaybackParameters(speed)
    }

    /** Temporary speed for long-press, without changing the remembered speed. */
    fun setTemporarySpeed(speed: Float?) {
        activePlayer.playbackParameters = PlaybackParameters(speed ?: _state.value.speed)
    }

    fun selectCaption(option: CaptionOption?) {
        _state.update { it.copy(selectedCaption = option) }
        applyCaption(option)
    }

    private fun applyCaption(option: CaptionOption?) {
        val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (option == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            player.trackSelectionParameters = builder.build()
            return
        }
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        val group = player.currentTracks.groups.firstOrNull { g ->
            g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { g.getTrackFormat(it).label == option.label }
        }
        if (group != null) {
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        } else {
            builder.setPreferredTextLanguage(option.languageTag)
        }
        player.trackSelectionParameters = builder.build()
    }

    /** Closes the mini player. */
    fun stop() {
        savePosition()
        resetEngines()
        _state.value = PlaybackUiState()
        syncSessionPlayer()
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    private fun resetEngines() {
        loadJob?.cancel()
        watchdogJob?.cancel()
        player.stop()
        player.clearMediaItems()
        if (_state.value.isWeb) web.stop()
        currentInfo = null
    }

    fun savePosition(finished: Boolean = false) {
        val s = _state.value
        val videoId = s.videoId ?: return
        if (s.loading) return
        // A finished video keeps its full length as the position: the thumbnail shows it as watched,
        // and playing it again still starts from the beginning (too close to the end to resume).
        val position = if (finished) activePlayer.duration.takeIf { it > 0 } ?: 0L else activePlayer.currentPosition
        scope.launch { watchHistory.updatePosition(videoId, position, System.currentTimeMillis()) }
    }

    /** The time a shared link asks to start at (…?t=1m30s), for the video now opening. */
    private var linkStartMs: Long? = null

    private fun startTimeOf(url: String): Long? {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return null
        val t = runCatching { uri.getQueryParameter("t") ?: uri.getQueryParameter("start") }.getOrNull()
            ?: uri.fragment?.removePrefix("t=")?.takeIf { uri.fragment?.startsWith("t=") == true }
            ?: return null
        t.toLongOrNull()?.let { return (it * 1000).takeIf { ms -> ms > 0 } }
        val match = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$").matchEntire(t) ?: return null
        val (h, m, sec) = match.destructured
        val total = (h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (sec.toLongOrNull() ?: 0)
        return (total * 1000).takeIf { it > 0 }
    }

    private suspend fun resumePositionMs(videoId: String?, durationSeconds: Long, isLive: Boolean): Long {
        if (videoId == null || isLive) return 0L
        linkStartMs?.let { return it }
        val pos = watchHistory.get(videoId)?.positionMs ?: return 0L
        val tooCloseToEnd = durationSeconds > 0 && pos > durationSeconds * 1000 - 15_000
        return if (pos > 10_000 && !tooCloseToEnd) pos else 0L
    }

    private suspend fun recordHistory(videoId: String?, url: String, positionMs: Long) {
        videoId ?: return
        val s = _state.value
        watchHistory.upsert(
            WatchHistoryEntry(
                videoId = videoId,
                url = url,
                title = s.title.ifEmpty { url },
                channelName = s.channelName,
                thumbnailUrl = s.thumbnailUrl,
                durationSeconds = s.details?.durationSeconds ?: s.preview?.durationSeconds ?: 0,
                positionMs = positionMs,
                watchedAt = System.currentTimeMillis(),
            )
        )
    }

    private fun currentMetadata(): MediaMetadata {
        val s = _state.value
        return MediaMetadata.Builder()
            .setTitle(s.title.ifEmpty { "JengTube" })
            .setDisplayTitle(s.title)
            .setArtist(s.channelName)
            .setArtworkUri(s.thumbnailUrl?.let(Uri::parse))
            .build()
    }

    private fun startService() {
        // Autoplaying the next video in the background used to start it again, which Android
        // refuses there (BackgroundServiceStartNotAllowedException) though it was still running.
        if (PlaybackService.running) return
        try {
            context.startService(Intent(context, PlaybackService::class.java))
        } catch (e: Exception) {
            logError("service", e, rootMessage(e))
        }
    }

    private fun logError(stage: String, error: Throwable, message: String) {
        val url = _state.value.url
        scope.launch {
            errorLog.insert(
                ErrorLogEntry(
                    time = System.currentTimeMillis(),
                    videoUrl = url,
                    stage = stage,
                    message = message,
                    stackTrace = error.stackTraceToString(),
                )
            )
        }
    }

    private fun rootMessage(e: Throwable): String {
        var t: Throwable = e
        val parts = mutableListOf<String>()
        while (true) {
            parts += (t.message ?: t.javaClass.simpleName)
            t = t.cause ?: break
            if (parts.size > 4) break
        }
        return parts.distinct().joinToString(" ← ")
    }

    private fun StreamInfo.toDetails() = VideoDetails(
        title = name.orEmpty(),
        channelName = uploaderName.orEmpty(),
        channelUrl = uploaderUrl,
        channelAvatarUrl = uploaderAvatars.best(240).also { xyz.jeng.jengtube.data.AvatarCache.put(uploaderUrl, it) },
        subscriberCount = uploaderSubscriberCount,
        viewCount = viewCount,
        likeCount = likeCount,
        uploadedText = textualUploadDate,
        description = description?.let { d ->
            if (d.type() == Description.Type.HTML) {
                HtmlCompat.fromHtml(d.content(), HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
            } else {
                d.content()
            }
        }.orEmpty(),
        thumbnailUrl = thumbnails.best(),
        durationSeconds = duration,
        isLive = streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM,
        related = relatedItems.toVideoItems(),
        chapters = streamSegments.orEmpty().map { Chapter(it.title.orEmpty(), it.startTimeSeconds * 1000L, it.previewUrl) },
        // The sharpest set of preview frames YouTube offers, for the picture above the seek bar.
        storyboard = runCatching { previewFrames.orEmpty() }.getOrDefault(emptyList())
            .filter { it.urls.isNotEmpty() && it.durationPerFrame > 0 && it.framesPerPageX > 0 && it.framesPerPageY > 0 }
            .maxByOrNull { it.frameWidth }
            ?.let { Storyboard(it.urls, it.frameWidth, it.frameHeight, it.totalCount, it.durationPerFrame, it.framesPerPageX, it.framesPerPageY) },
    )

    private fun StreamInfo.toMetadata(): MediaMetadata = MediaMetadata.Builder()
        .setTitle(name)
        .setArtist(uploaderName)
        .setDisplayTitle(name)
        .setArtworkUri(thumbnails.best()?.let(Uri::parse))
        .build()
}
