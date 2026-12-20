package xyz.jeng.jengtube.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.HttpDataSource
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
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.StreamInfo
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeLink
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.db.ErrorLogDao
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.data.db.FallbackVideo
import xyz.jeng.jengtube.data.db.FallbackVideoDao
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.data.isMixId
import xyz.jeng.jengtube.data.mixOf
import xyz.jeng.jengtube.data.videoIdOf
import xyz.jeng.jengtube.data.watchUrl
import xyz.jeng.jengtube.download.Downloads
import xyz.jeng.jengtube.i18n.tr
import xyz.jeng.jengtube.player.web.WebPlayer
import xyz.jeng.jengtube.sponsor.SkipSegment
import xyz.jeng.jengtube.sponsor.SponsorBlock

/** After a failed connection, wait this long before each new try (while the phone says it's online). */
private val RETRY_DELAYS_MS = longArrayOf(2_000, 4_000, 8_000, 15_000, 30_000)

/** Stop waiting for the connection to come back after this long. */
private const val OFFLINE_WAIT_MS = 30 * 60_000L

/** Fresh stream links in a row after HTTP 403s, before using the web player. */
private const val MAX_LINK_REFRESHES = 2

/** Links that worked this long count as good: a 403 after that starts the count again. */
private const val LINKS_WORKED_MS = 2 * 60_000L

/** Reloads of a stuck web page for one video, before giving up on it. */
private const val MAX_WEB_RECOVERIES = 5

/** Links refused this long before they expire weren't stale: fresh ones get refused the same way. */
private const val FRESH_LINKS_MINUTES = 60

/** A video YouTube refused with a 403 goes straight to the web player for this long. */
private const val REMEMBER_403_MS = 24 * 3600_000L

/** Keeps the phone awake while the next video loads with the screen off. */
private const val LOADING_WAKE_MS = 60_000L

/**
 * Owns the app-wide players and everything about the current video. Lives as long as the
 * process, so playback survives the activity going away (background play / PiP).
 *
 * Two engines: the native ExoPlayer (NewPipeExtractor streams) and, when that fails, the
 * YouTube web page in a WebView ([WebPlayer]). The MediaSession always points at the active one.
 * All methods must be called on the main thread.
 *
 * Helpers, one job each: [SponsorSkipper] (SponsorBlock), [PlaybackMonitor] (calls, stalls, a
 * stuck web page), [PlaybackDiagnostics] (the rolling log behind stall reports), [PlayHistory]
 * (previous / Up next), [ResumePositions] (watch history and start times) and [WebDetailsLoader].
 */
class PlaybackController(
    private val context: Context,
    private val repo: YoutubeRepository,
    private val settings: SettingsRepository,
    watchHistory: xyz.jeng.jengtube.data.WatchHistory,
    private val errorLog: ErrorLogDao,
    private val fallbacks: FallbackVideoDao,
    private val downloads: Downloads,
    sponsorBlock: () -> SponsorBlock,
    private val watchTime: xyz.jeng.jengtube.data.WatchTime,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    // Declared before init: the watchers started there use them right away.
    private val diagnostics = PlaybackDiagnostics(
        scope, errorLog,
        recovered = { !_state.value.hasVideo || activePlayer.isPlaying },
        currentUrl = { _state.value.url },
    )
    private val history = PlayHistory()
    private val positions = ResumePositions(scope, watchHistory)
    private val sponsor = SponsorSkipper(scope, _state, { activePlayer }, sponsorBlock)
    private val webDetails = WebDetailsLoader(repo) { stage, e -> logError(stage, e, rootMessage(e)) }

    /** Recoveries tried for the current video's stuck web player (see [recoverStuckWeb]). */
    private var webRecoveries = 0
    /** Fresh stream links fetched in a row after 403s for the current video, and when the last were. */
    private var linkRefreshes = 0
    private var linksRefreshedAt = 0L
    /** YouTube refused the current video's native streams: trying native again can't help. */
    private var nativeRefused = false

    private val network = NetworkStatus(context)
    /** Failed connections in a row for the current video, while the phone was online. */
    private var networkRetries = 0
    private var webNetworkJob: Job? = null
    private val loadingWakeLock by lazy {
        (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "JengTube:loading")
            .apply { setReferenceCounted(false) }
    }

    private var loadJob: Job? = null
    private var watchdogJob: Job? = null
    private var currentInfo: StreamInfo? = null
    private var session: MediaSession? = null
    private var autoplay = true
    /** The quality you picked, and for which video: kept when that video's links are fetched again. */
    private var pickedQuality: Pair<String?, String>? = null
    /** The caption track built into the current media source (captions load only once you pick one). */
    private var captionInSource: CaptionOption? = null
    /** The next [play] skips saved stream info ([retry]). */
    private var forceFresh = false
    private var prefetchJob: Job? = null
    /** Fetching the playlist being played, or more of it. */
    private var playlistJob: Job? = null
    /** Caption languages you picked, applied to the next videos too (for this run of the app). */
    private var preferredCaptionLang: String? = null
    private var preferredSecondLang: String? = null
    private var secondJob: Job? = null

    init {
        scope.launch {
            settings.settings.collect { s ->
                autoplay = s.autoplay
                sponsor.enabled = s.sponsorBlock
                sponsor.skipCategories = s.sponsorSkip
                _state.update { it.copy(autoplay = s.autoplay) }
            }
        }
        sponsor.start()
        scope.launch { fallbacks.forgetConnectionProblems() }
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

    private var monitor: PlaybackMonitor? = null

    // What the MediaSession sees: the engines plus previous/next.
    private val nativeSessionPlayer by lazy { QueuePlayer(player, ::playNextLater, ::playPreviousLater) }
    private val webSessionPlayer by lazy { QueuePlayer(web.player, ::playNextLater, ::playPreviousLater) }

    /** The player currently making sound: what the UI, notification and lock screen control. */
    val activePlayer: Player get() = if (_state.value.isWeb) web.player else player

    /** Kept out of autoplay: videos marked "Not interested" and channels you don't want (set by AppContainer). */
    var allows: (VideoItem) -> Boolean
        get() = history.allows
        set(value) { history.allows = value }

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
            // Start once 1 s is buffered (default 2.5 s), and resume after a stall at 2 s (default 5 s):
            // videos start noticeably sooner and the rest keeps buffering while they play.
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
                        androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
                        1_000,
                        2_000,
                    )
                    .build()
            )
            .build()

        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = onNativeError(error)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    watchdogJob?.cancel()
                    networkRetries = 0
                }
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

        monitor = PlaybackMonitor(
            context, scope, state, exo, { web }, { activePlayer }, diagnostics,
            onWebStuck = ::recoverStuckWeb,
            onPlayingSecond = { s -> watchTime.addSecond(s.channelName) },
        ).also { it.start() }

        // Periodically persist the resume position.
        scope.launch {
            while (isActive) {
                delay(10_000)
                if (_state.value.hasVideo && activePlayer.isPlaying) savePosition()
            }
        }
        return exo
    }

    private fun onNativeError(error: PlaybackException) {
        val message = "${error.errorCodeName}: ${rootMessage(error)}"
        val s = _state.value
        if (s.isWeb) return
        val position = player.currentPosition
        if (!s.offline && s.videoId != null && s.url != null && isConnectionProblem(error)) {
            savePosition()
            retryWhenOnline(s.url, s.videoId, position, error)
            return
        }
        // A 403 usually means the stream links went stale (they expire, or YouTube stops accepting
        // them mid-video). Fetch fresh links and carry on where it stopped; if those are refused too,
        // try once more after a short pause before giving up on the native player (#32).
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && !s.offline &&
            s.videoId != null && s.url != null
        ) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - linksRefreshedAt > LINKS_WORKED_MS) linkRefreshes = 0
            if (isTokenRefusal(error, position)) {
                // YouTube now wants a token the visionOS links can't carry and refuses them after about
                // a minute of video (NewPipe #13824). Fresh links were refused at the same spot within
                // seconds, so they only made the gap longer (#44, #47, #48): go to the web player now.
                diag("native player got $message after ${position / 1000} s with links that don't expire soon: " +
                    "YouTube wants a token for them, switching to the web player")
                nativeRefused = true
                savePosition()
                fallbackToWeb(reason = message, remember = true, startMs = position)
                return
            }
            if (linkRefreshes < MAX_LINK_REFRESHES) {
                linkRefreshes++
                linksRefreshedAt = now
                diag("native player got $message: fetching fresh stream links ($linkRefreshes of $MAX_LINK_REFRESHES)")
                savePosition()
                holdSession(s.videoId, s.toMetadata(), nativeSessionPlayer.wantsToPlay)
                loadJob?.cancel()
                _state.update { it.copy(loading = true, error = null) }
                val pause = if (linkRefreshes > 1) 3_000L else 0L
                loadJob = scope.launch {
                    delay(pause)
                    loadNative(s.url, s.videoId, fresh = true, startMs = position)
                }
                return
            }
        }
        logError("playback", error, message, details = refusedRequest(error, position))
        val refused = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        if (refused) nativeRefused = true
        when {
            s.offline -> _state.update { it.copy(error = "The downloaded file couldn't play: $message", loading = false) }
            // Remember videos YouTube refuses to serve us (HTTP 403 etc.).
            s.videoId != null -> fallbackToWeb(reason = message, remember = refused, startMs = position.takeIf { it > 0 })
            else -> _state.update { it.copy(error = message, loading = false) }
        }
    }

    /**
     * A 403 on a visionOS link well before it expires, once the video has been playing: YouTube's token
     * check, not stale links (see [onNativeError]).
     */
    private fun isTokenRefusal(error: Throwable, positionMs: Long): Boolean {
        if (positionMs < 20_000) return false
        val uri = refusedUri(error) ?: return false
        fun param(name: String) = runCatching { uri.getQueryParameter(name) }.getOrNull()
        if (param("c") != "VISIONOS") return false
        val minutesLeft = param("expire")?.toLongOrNull()?.let { (it - System.currentTimeMillis() / 1000) / 60 } ?: return false
        return minutesLeft > FRESH_LINKS_MINUTES
    }

    private fun refusedUri(error: Throwable): Uri? =
        generateSequence(error) { it.cause }.take(10)
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
            ?.dataSpec?.uri?.takeIf { it.isHierarchical }

    /** Which request the server refused, for the error report (no address or signature in it). */
    private fun refusedRequest(error: Throwable, positionMs: Long): String {
        val uri = refusedUri(error) ?: return ""
        fun param(name: String) = runCatching { uri.getQueryParameter(name) }.getOrNull() ?: "?"
        val minutesLeft = param("expire").toLongOrNull()?.let { (it - System.currentTimeMillis() / 1000) / 60 }
        return "\nRefused request: client=${param("c")} itag=${param("itag")} links expire in ${minutesLeft ?: "?"} min, " +
            "position=${positionMs / 1000} s, fresh links fetched=$linkRefreshes, quality=${_state.value.selectedQuality?.label}\n"
    }

    /**
     * The connection failed, which says nothing about this video: wait for it to come back and carry
     * on from [startMs]. The web player needs the same connection, so switching to it only got stuck
     * there, and the video was remembered as "web player only" for no reason (#28, #30).
     */
    private fun retryWhenOnline(url: String, videoId: String, startMs: Long?, error: Throwable) {
        watchdogJob?.cancel()
        loadJob?.cancel()
        val online = network.isUsable
        diag("no connection (online=$online, failures=$networkRetries): ${rootMessage(error)}")
        if (online && networkRetries >= RETRY_DELAYS_MS.size) {
            giveUpOnConnection(error)
            return
        }
        val pause = RETRY_DELAYS_MS[networkRetries.coerceAtMost(RETRY_DELAYS_MS.size - 1)]
        if (online) networkRetries++
        holdSession(videoId, _state.value.toMetadata(), nativeSessionPlayer.wantsToPlay)
        player.stop()
        // A single hiccup just keeps loading; anything longer says what it's waiting for.
        val note = if (online && networkRetries < 2) null else tr("Can't reach YouTube. Trying again when the connection is back.")
        _state.update { it.copy(loading = note == null, error = note) }
        loadJob = scope.launch {
            if (!network.awaitUsable(OFFLINE_WAIT_MS)) {
                giveUpOnConnection(error)
                return@launch
            }
            delay(pause)
            _state.update { it.copy(loading = true, error = null) }
            loadNative(url, videoId, startMs = startMs)
        }
    }

    private fun giveUpOnConnection(error: Throwable) {
        logError("connection", error, rootMessage(error))
        player.stop()
        _state.update { it.copy(loading = false, error = tr("Can't reach YouTube. Check your internet connection.")) }
        releaseHold()
    }

    /**
     * Keeps the notification and the foreground service while the player is empty (see
     * [QueuePlayer.hold]). Call it before emptying a player; [releaseHold] once the next one has a video.
     */
    private fun holdSession(videoId: String?, metadata: MediaMetadata, playing: Boolean = true) {
        nativeSessionPlayer.hold(
            MediaItem.Builder().setMediaId(videoId.orEmpty()).setMediaMetadata(metadata).build(),
            playing,
        )
        session?.let { if (it.player !== nativeSessionPlayer) it.player = nativeSessionPlayer }
        loadingWakeLock.acquire(LOADING_WAKE_MS)
    }

    private fun releaseHold() {
        nativeSessionPlayer.releaseHold()
        if (loadingWakeLock.isHeld) loadingWakeLock.release()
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

    // ---- Diagnostics ----

    /** Adds to the rolling log of playback events (see [PlaybackDiagnostics]). */
    fun diag(message: String) = diagnostics.add(message)

    /** Saves the rolling log to the Error log, if playback really stalled since the last save. */
    fun saveDiagnostics(stage: String, message: String) = diagnostics.save(stage, message)

    /** Minimize/expand, PiP and going to the background can make the web page pause by itself. */
    fun onWindowChanged(reason: String = "") {
        diagnostics.onWindowChanged(reason)
        if (_state.value.isWeb) web.holdPlaying(8_000)
    }

    /** The web player stayed loading for [WEB_STUCK_SECONDS]: reload the page, then try native once. */
    private fun recoverStuckWeb() {
        val s = _state.value
        val videoId = s.videoId ?: return
        if (webNetworkJob?.isActive == true) return
        if (!network.isUsable) {
            // Reloading can't help without a connection: do it when that's back.
            diag("web player waiting for the connection")
            webNetworkJob = scope.launch {
                if (!network.awaitUsable(OFFLINE_WAIT_MS)) return@launch
                val now = _state.value
                if (now.isWeb && now.videoId == videoId && web.player.playbackState == Player.STATE_BUFFERING) {
                    web.load(videoId, web.player.currentPosition / 1000, now.toMetadata())
                }
            }
            return
        }
        diagnostics.markProblem()
        webRecoveries++
        when {
            // Once, unless YouTube already refused this video's native streams: then only the page can play it.
            webRecoveries == 2 && !nativeRefused -> {
                diag("web player still stuck after reloading: trying the native player again")
                tryNative()
            }
            webRecoveries <= MAX_WEB_RECOVERIES -> {
                diag("web player stuck for $WEB_STUCK_SECONDS s (${diagnostics.where(s)}): reloading the page ($webRecoveries of $MAX_WEB_RECOVERIES)")
                web.load(videoId, web.player.pagePositionMs / 1000, s.toMetadata())
            }
            else -> diag("web player stuck again (gave up reloading it for this video)")
        }
        diagnostics.saveSoon("stall-diagnostics") { "Web player stuck loading ${diagnostics.where(_state.value)}" }
    }

    // ---- Starting a video ----

    /**
     * [preferAudio]: play the downloaded audio file of this video rather than the downloaded video.
     * [keepPlaylist]: stay in the playlist being played. Otherwise this video leaves it, like on YouTube.
     */
    fun play(
        url: String,
        preview: VideoItem? = null,
        rememberCurrent: Boolean = true,
        expand: Boolean = true,
        preferAudio: Boolean = false,
        keepPlaylist: Boolean = false,
    ) {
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
        if (rememberCurrent) current.asVideoItem()?.let(history::push)
        videoId?.let(history::markPlayed)
        // Before the players are emptied, so the service stays in the foreground.
        holdSession(videoId, PlaybackUiState(url = url, preview = preview).toMetadata())
        resetEngines()
        webRecoveries = 0
        monitor?.resetWebStuck()
        linkRefreshes = 0
        nativeRefused = false
        networkRetries = 0
        positions.linkStartMs = startTimeOf(url)
        val playlist = if (keepPlaylist) current.playlist?.at(videoId) else null
        _state.value = PlaybackUiState(
            url = url,
            videoId = videoId,
            preview = preview,
            loading = true,
            expanded = if (expand) true else current.expanded,
            speed = current.speed,
            autoplay = autoplay,
            hasPrevious = history.hasPrevious || playlist?.previous != null,
            queue = current.queue.filter { it.id != videoId },
            playlist = playlist,
            upNext = current.queue.firstOrNull { it.id != videoId } ?: playlist?.next,
        )
        sponsor.onNewVideo(videoId)
        captionInSource = null
        prefetchJob?.cancel()
        val fresh = forceFresh
        forceFresh = false
        // Loop is per video, like on YouTube.
        player.repeatMode = Player.REPEAT_MODE_OFF
        web.loop = false
        syncSessionPlayer()
        startService()

        loadJob = scope.launch {
            val local = videoId?.let { downloads.localUri(it, preferAudio) }
            if (local != null) {
                loadOffline(local, videoId!!, url)
            } else if (videoId != null && fallbacks.contains(videoId, System.currentTimeMillis() - REMEMBER_403_MS)) {
                nativeRefused = true // remembered as not playing natively: a stuck page gets reloaded instead
                startWeb(reason = null)
            } else {
                loadNative(url, videoId, fresh)
            }
        }
    }

    /** A downloaded video: plays from the phone; details (comments, Up next) load if online. */
    private suspend fun loadOffline(file: Uri, videoId: String, url: String) {
        val entry = downloads.entry(videoId)
        val s = _state.value
        val minimal = VideoDetails(
            title = entry?.title ?: s.title,
            channelName = entry?.channelName ?: s.channelName,
            channelUrl = s.preview?.channelUrl,
            channelAvatarUrl = s.preview?.channelAvatarUrl,
            subscriberCount = -1,
            viewCount = -1,
            likeCount = -1,
            uploadedText = null,
            description = "",
            thumbnailUrl = entry?.thumbnailUrl ?: s.thumbnailUrl,
            durationSeconds = entry?.durationSeconds ?: 0,
            isLive = false,
            related = emptyList(),
        )
        val audioOnly = file.toString().startsWith("content://") || file.path.orEmpty().endsWith(".m4a")
        _state.update { it.copy(details = minimal, offline = true, offlineAudio = audioOnly) }
        val resumeAt = positions.startAt(videoId, minimal.durationSeconds, false)
        val item = MediaItem.Builder()
            .setUri(file)
            .setMediaId(videoId)
            .setMediaMetadata(_state.value.toMetadata())
            .build()
        player.setMediaItem(item, resumeAt)
        player.prepare()
        player.playWhenReady = nativeSessionPlayer.wantsToPlay
        releaseHold()
        player.playbackParameters = PlaybackParameters(_state.value.speed)
        _state.update { it.copy(loading = false) }
        positions.record(_state.value, videoId, url, resumeAt)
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

    /** [startMs]: carry on from here (after an error) instead of the saved position. */
    private suspend fun loadNative(url: String, videoId: String?, fresh: Boolean = false, startMs: Long? = null) {
        try {
            val info = repo.streamInfo(url, fresh)
            currentInfo = info
            val details = info.toDetails()
            val qualities = StreamSelector.qualityOptions(info)
            val picked = pickedQuality?.takeIf { it.first == videoId }?.second
            val quality = qualities.firstOrNull { it.label == picked }
                ?: StreamSelector.defaultQuality(qualities, settings.current().defaultQuality)
            val captions = StreamSelector.captionOptions(info)
            // The caption language you picked last time, if this video has it.
            val caption = preferredCaptionLang?.let { lang ->
                captions.firstOrNull { it.languageTag == lang && !it.autoGenerated } ?: captions.firstOrNull { it.languageTag == lang }
            }
            _state.update {
                it.copy(details = details, qualities = qualities, selectedQuality = quality, captions = captions, selectedCaption = caption)
            }
            updateUpNext()

            val resumeAt = startMs?.takeIf { !details.isLive }
                ?: positions.startAt(videoId, details.durationSeconds, details.isLive)
            // Only the caption track in use: each one is a separate download that the video would wait
            // for. One you pick later is added then (see selectCaption).
            captionInSource = caption
            val source = withContext(Dispatchers.IO) {
                MediaSourceBuilder.build(info, quality?.stream, StreamSelector.bestAudio(info), listOfNotNull(caption), info.toMetadata())
            }
            player.setMediaSource(source, resumeAt)
            player.prepare()
            player.playWhenReady = nativeSessionPlayer.wantsToPlay
            releaseHold()
            player.playbackParameters = PlaybackParameters(_state.value.speed)
            applyCaption(caption)
            _state.update { it.copy(loading = false) }
            restoreSecondCaption()
            startWatchdog(videoId)
            positions.record(_state.value, videoId, url, resumeAt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (videoId != null && isConnectionProblem(e)) {
                retryWhenOnline(url, videoId, startMs, e)
                return
            }
            val message = rootMessage(e)
            logError("extraction", e, message)
            val restricted = restrictedVideoReason(e)
            if (restricted != null) {
                // The web player can't play it either: say why (its button is still there to try).
                diag("YouTube won't play this video without the right account: $message")
                _state.update { it.copy(loading = false, error = tr(restricted)) }
                releaseHold()
                if (videoId != null && _state.value.details == null) loadWebDetails(videoId, url)
            } else if (videoId != null) {
                // A web page instead of data is YouTube's hiccup, not this video's: try it natively next time (#42).
                fallbackToWeb(reason = message, remember = !message.contains("Got HTML document"))
            } else {
                _state.update { it.copy(loading = false, error = message) }
                releaseHold()
            }
        }
    }

    /**
     * If the native player hasn't started after 8 s, switch to the web player for this play. On a slow
     * connection that is still receiving the video, wait up to 16 s instead: switching then only
     * started over in the web player (#22).
     */
    private fun startWatchdog(videoId: String?) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            delay(8_000)
            fun stillStuck(): Boolean {
                val s = _state.value
                return !s.isWeb && s.videoId == videoId && !player.isPlaying && player.playbackState != Player.STATE_READY
            }
            if (!stillStuck()) return@launch
            val bufferedAt8 = player.bufferedPosition
            delay(1_000)
            val receiving = player.bufferedPosition > bufferedAt8
            if (receiving) {
                diag("native player still loading after 9 s but receiving data: waiting a little longer")
                delay(7_000)
            }
            val url = _state.value.url
            if (stillStuck() && !network.isUsable && videoId != null && url != null) {
                retryWhenOnline(url, videoId, player.currentPosition, java.net.SocketException("offline while loading"))
            } else if (stillStuck()) {
                val seconds = if (receiving) 16 else 9
                fallbackToWeb(reason = "The native player didn't start within $seconds seconds", remember = false)
            }
        }
    }

    // ---- Web player ----

    /**
     * Switches the current video to the web player. [startMs]: where the native player stopped (after
     * an error it's empty and can't say).
     */
    fun fallbackToWeb(reason: String?, remember: Boolean, startMs: Long? = null) {
        val videoId = _state.value.videoId ?: return
        if (_state.value.isWeb) return
        loadJob?.cancel() // e.g. still waiting for the connection
        if (remember && networkRetries == 0) scope.launch { fallbacks.add(FallbackVideo(videoId, System.currentTimeMillis(), reason)) }
        scope.launch { if (_state.value.videoId == videoId) startWeb(reason, startMs) }
    }

    private suspend fun startWeb(reason: String?, startMs: Long? = null) {
        val s = _state.value
        val videoId = s.videoId ?: return
        watchdogJob?.cancel()
        val nativePosition = startMs ?: if (player.playbackState == Player.STATE_READY) player.currentPosition else 0L
        val resumeAt = nativePosition.takeIf { it > 0 } ?: positions.startAt(videoId, s.durationSeconds, false)
        // Something else started while the position was read.
        if (_state.value.videoId != videoId || _state.value.isWeb) return
        diag("switched to the web player: ${reason ?: "this video plays on the web player (remembered)"}")
        monitor?.resetWebStuck()
        // The session moves from one player to the other without ever being empty.
        holdSession(videoId, s.toMetadata())
        player.stop()
        player.clearMediaItems()
        _state.update { it.copy(mode = PlayerMode.WEB, webReason = reason, error = null, loading = false) }
        web.load(videoId, resumeAt / 1000, _state.value.toMetadata())
        syncSessionPlayer()
        // Not the wake lock: the page still has to load (it runs out by itself).
        nativeSessionPlayer.releaseHold()
        web.player.playbackParameters = PlaybackParameters(_state.value.speed)
        if (_state.value.details == null) loadWebDetails(videoId, s.url)
        positions.record(_state.value, videoId, s.url ?: return, resumeAt)
    }

    /** From the web player: try NewPipe again and forget this video's fallback entry. */
    fun tryNative() {
        val s = _state.value
        val url = s.url ?: return
        val videoId = s.videoId
        loadJob?.cancel()
        holdSession(videoId, s.toMetadata())
        web.stop()
        diag("back to the native player")
        _state.update { it.copy(mode = PlayerMode.NATIVE, webReason = null, loading = true, error = null) }
        syncSessionPlayer()
        loadJob = scope.launch {
            if (videoId != null) fallbacks.remove(videoId)
            loadNative(url, videoId, fresh = true)
        }
    }

    private fun loadWebDetails(videoId: String, url: String?) {
        scope.launch {
            val details = webDetails.load(videoId, url, _state.value.preview) { awaitPageTitle(videoId) }
            if (details != null && _state.value.videoId == videoId) {
                _state.update { it.copy(details = details) }
                updateUpNext()
            }
            // For "Search in video": the web player has no caption list of its own.
            if (_state.value.videoId == videoId && _state.value.isWeb) captionsForSearch()
        }
    }

    /**
     * The caption tracks for searching inside the video. The web player skips (or failed) the native
     * extraction that normally lists them, so they are fetched here, once more fresh if that fails.
     */
    suspend fun captionsForSearch(): List<CaptionOption> {
        val s = _state.value
        if (s.captions.isNotEmpty()) return s.captions
        val url = s.url ?: return emptyList()
        for (fresh in listOf(false, true)) {
            try {
                val captions = StreamSelector.captionOptions(repo.streamInfo(url, fresh))
                if (_state.value.url == url && _state.value.captions.isEmpty()) _state.update { it.copy(captions = captions) }
                return captions
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Try once more without the saved copy.
            }
        }
        return emptyList()
    }

    /** The web page's title, once YouTube has filled it in (for videos opened from a link). */
    private suspend fun awaitPageTitle(videoId: String): String? {
        repeat(30) {
            if (_state.value.videoId != videoId) return null
            web.pageTitle?.let { return it }
            delay(500)
        }
        return null
    }

    /** YouTube's page started its own next video: replace it with ours (or stop if autoplay is off). */
    private fun onWebPageMovedOn() {
        val s = _state.value
        if (!s.isWeb) return
        when {
            s.loop && s.videoId != null -> web.load(s.videoId, 0, s.toMetadata()) // back to the same video
            autoplay || s.hasMoreInLine -> playNext()
            else -> web.player.pause()
        }
    }

    // ---- SponsorBlock ----

    /** "Skip" button for a part that isn't skipped automatically. */
    fun skipSegment(segment: SkipSegment) = sponsor.skip(segment)

    /** "Undo" after an automatic skip: back to where the part starts (it won't be skipped again). */
    fun undoSkip() = sponsor.undo()

    fun dismissSkipNotice() = sponsor.dismissNotice()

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
            durationSeconds = s.durationSeconds,
            quality = quality,
        )
        scope.launch { settings.setDownloadQuality(quality) }
    }

    // ---- Queue ----

    private fun updateUpNext() {
        _state.update { s -> s.copy(upNext = history.upNext(s)) }
        if (_state.value.playlist?.runningOut == true) extendPlaylist()
        prefetchUpNext()
    }

    /** Fetches the next video's streams while this one plays, so autoplay and "next" start at once. */
    private fun prefetchUpNext() {
        prefetchJob?.cancel()
        // Only when it will really play next (autoplay, the queue or a playlist): every fetch is a request to
        // YouTube, and too many of them get the phone's address refused (HTTP 403/429).
        if (!autoplay && !_state.value.hasMoreInLine) return
        val next = _state.value.upNext ?: return
        prefetchJob = scope.launch {
            delay(4_000) // let the current video get going first
            val s = _state.value
            if (s.upNext?.id == next.id && !s.loading) repo.prefetchStreamInfo(next.url)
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

    // ---- Playlists and mixes ----

    /** Plays a playlist from [start] (else its first video), with [more] to fetch when it runs out. */
    fun playPlaylist(
        id: String,
        title: String,
        videos: List<VideoItem>,
        start: VideoItem? = null,
        shuffle: Boolean = false,
        more: Page? = null,
    ) {
        val playlist = PlayingPlaylist.of(id, title, videos, start?.id, shuffle, more) ?: return
        val first = playlist.current ?: return
        play(first.url, first)
        enterPlaylist(playlist)
    }

    /** Plays a mix: its first video at once, the rest of the list as soon as YouTube sends it. */
    fun playMix(mix: SearchResult.Playlist, preview: VideoItem? = null) {
        val seed = mix.seedVideoId ?: return
        val first = preview ?: VideoItem(
            url = watchUrl(seed), id = seed, title = mix.title, thumbnailUrl = mix.thumbnailUrl,
            channelName = mix.channelName.orEmpty(), channelUrl = null, channelAvatarUrl = null, viewCount = -1,
            durationSeconds = 0, uploadedText = null, isLive = false,
        )
        play(first.url, first)
        loadPlaylistAround(first, mix.id, mix.title)
    }

    /** "Start mix" on a video. */
    fun startMix(item: VideoItem) = playMix(mixOf(item), item)

    /** A link to a video, which may be part of a playlist. */
    fun open(link: YoutubeLink.Video) {
        play(link.url)
        val list = link.playlistId ?: return
        val first = _state.value.asVideoItem() ?: return
        loadPlaylistAround(first, list, if (isMixId(list)) tr("Mix") else tr("Playlist"))
    }

    /** [first] is already playing: fetches the playlist it's in. */
    private fun loadPlaylistAround(first: VideoItem, id: String, title: String) {
        enterPlaylist(PlayingPlaylist(id, title, listOf(first), seedId = first.id, loading = true))
        playlistJob = scope.launch {
            try {
                val page = repo.playlistPage(id, first.id)
                var videos = page.videos
                var next = page.nextPage
                // The video can be further down a long playlist.
                while (next != null && !isMixId(id) && videos.size < 500 && videos.none { it.id == first.id }) {
                    val more = repo.playlistMore(id, first.id, next)
                    videos = videos + more.items
                    next = more.nextPage
                }
                if (isMixId(id)) videos = videos.filter { it.id == first.id || history.allows(it) }
                updatePlaylist(id) { it.loaded(page.title, videos, next) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Not every video has a mix, and a linked playlist can be private: the video plays on.
                diag("couldn't load the playlist $id: ${rootMessage(e)}")
                updatePlaylist(id) { if (it.isMix) it.copy(loading = false, failed = true) else null }
            }
        }
    }

    private fun enterPlaylist(playlist: PlayingPlaylist) {
        playlistJob?.cancel()
        playlistJob = null
        _state.update {
            it.copy(playlist = playlist, queue = emptyList(), hasPrevious = history.hasPrevious || playlist.previous != null)
        }
        updateUpNext()
    }

    /** Changes the playlist, unless another one (or none) is playing by now. */
    private fun updatePlaylist(id: String, change: (PlayingPlaylist) -> PlayingPlaylist?) {
        val playlist = _state.value.playlist?.takeIf { it.id == id } ?: return
        val changed = change(playlist)
        _state.update { it.copy(playlist = changed, hasPrevious = history.hasPrevious || changed?.previous != null) }
        updateUpNext()
    }

    /** Fetches the next part of the playlist. A mix always has one. */
    fun extendPlaylist() {
        val playlist = _state.value.playlist ?: return
        val page = playlist.more ?: return
        if (playlistJob?.isActive == true) return
        playlistJob = scope.launch {
            try {
                val more = repo.playlistMore(playlist.id, playlist.seedId, page)
                val videos = if (playlist.isMix) more.items.filter(history.allows) else more.items
                updatePlaylist(playlist.id) { if (it.more === page) it.extended(videos, more.nextPage) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Tried again with the next video.
                diag("couldn't load more of the playlist ${playlist.id}: ${rootMessage(e)}")
            }
        }
    }

    fun setPlaylistShuffle(on: Boolean) {
        _state.value.playlist?.let { p -> updatePlaylist(p.id) { it.withShuffle(on) } }
    }

    fun setPlaylistLoop(on: Boolean) {
        _state.value.playlist?.let { p -> updatePlaylist(p.id) { it.copy(loop = on) } }
    }

    /** Keeps the video playing, without the rest of its playlist. */
    fun leavePlaylist() {
        playlistJob?.cancel()
        _state.update { it.copy(playlist = null, hasPrevious = history.hasPrevious) }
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
        if (!autoplay && !_state.value.hasMoreInLine) return // the queue and playlists play even with autoplay off
        val endedId = _state.value.videoId
        scope.launch {
            delay(1_500) // a short pause between videos
            if (_state.value.videoId == endedId) playNext()
        }
    }

    fun playNext() {
        val next = _state.value.upNext ?: return
        val s = _state.value
        // After the last video of a playlist come related ones, which aren't part of it.
        val keep = s.queue.firstOrNull()?.id == next.id || s.playlist?.has(next.id) == true
        play(next.url, next, rememberCurrent = true, expand = false, keepPlaylist = keep)
    }

    fun playPrevious() {
        val s = _state.value
        val before = s.playlist?.takeIf { it.current?.id == s.videoId }?.previous
        if (before != null) {
            play(before.url, before, rememberCurrent = false, expand = false, keepPlaylist = true)
            return
        }
        val previous = history.popPrevious()
        if (previous == null) {
            activePlayer.seekTo(0)
            return
        }
        play(previous.url, previous, rememberCurrent = false, expand = false, keepPlaylist = s.playlist?.has(previous.id) == true)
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
        forceFresh = true
        play(url, s.preview, rememberCurrent = false, keepPlaylist = true)
    }

    // ---- Player settings ----

    fun selectQuality(option: QualityOption) {
        val info = currentInfo ?: return
        if (option == _state.value.selectedQuality || _state.value.isWeb) return
        val position = player.currentPosition
        val wasPlaying = player.playWhenReady
        pickedQuality = _state.value.videoId to option.label
        _state.update { it.copy(selectedQuality = option) }
        scope.launch {
            try {
                val source = withContext(Dispatchers.IO) {
                    MediaSourceBuilder.build(
                        info, option.stream, StreamSelector.bestAudio(info), listOfNotNull(captionInSource), info.toMetadata()
                    )
                }
                // Another video, fresh links, the web player or another quality came first.
                if (currentInfo !== info || _state.value.isWeb || _state.value.selectedQuality != option) return@launch
                player.setMediaSource(source, position)
                player.prepare()
                player.playWhenReady = wasPlaying
                applyCaption(_state.value.selectedCaption)
            } catch (e: CancellationException) {
                throw e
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
        preferredCaptionLang = option?.languageTag
        _state.update { it.copy(selectedCaption = option) }
        val info = currentInfo
        if (option == null || option == captionInSource || info == null || _state.value.isWeb || _state.value.offline) {
            applyCaption(option)
            return
        }
        // Add this caption track to the source, carrying on from the same point.
        val position = player.currentPosition
        val wasPlaying = player.playWhenReady
        val video = _state.value.selectedQuality?.stream
        scope.launch {
            try {
                val source = withContext(Dispatchers.IO) {
                    MediaSourceBuilder.build(info, video, StreamSelector.bestAudio(info), listOf(option), info.toMetadata())
                }
                if (currentInfo !== info || _state.value.isWeb) return@launch
                captionInSource = option
                player.setMediaSource(source, position)
                player.prepare()
                player.playWhenReady = wasPlaying
                applyCaption(option)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logError("captions", e, rootMessage(e))
            }
        }
    }

    /** The second subtitle line (null = off). Also used for the next videos that have this language. */
    fun selectSecondCaption(option: SecondCaption?) {
        preferredSecondLang = option?.languageTag
        showSecondCaption(option)
    }

    private fun showSecondCaption(option: SecondCaption?) {
        secondJob?.cancel()
        _state.update { it.copy(secondCaption = option, secondLines = emptyList(), secondCaptionNote = null) }
        if (option == null) return
        val videoId = _state.value.videoId
        secondJob = scope.launch {
            try {
                val lines = xyz.jeng.jengtube.data.Transcripts.load(option.url)
                if (_state.value.videoId == videoId && _state.value.secondCaption == option) {
                    _state.update { it.copy(secondLines = lines) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: xyz.jeng.jengtube.data.Transcripts.RateLimited) {
                // YouTube's limit, not a bug: say so on the picture for a moment, no error report.
                if (_state.value.secondCaption == option) _state.update { it.copy(secondCaptionNote = e.message) }
                delay(6_000)
                if (_state.value.secondCaption == option) _state.update { it.copy(secondCaptionNote = null) }
            } catch (e: Throwable) {
                logError("second-captions", e, rootMessage(e))
            }
        }
    }

    private fun restoreSecondCaption() {
        val lang = preferredSecondLang ?: return
        val options = _state.value.secondCaptionOptions().filter { it.languageTag.startsWith(lang) || lang.startsWith(it.languageTag) }
        val pick = options.firstOrNull { !it.translated } ?: options.firstOrNull() ?: return
        showSecondCaption(pick)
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

    // ---- Stopping ----

    /** Closes the mini player. */
    fun stop() {
        savePosition()
        resetEngines()
        _state.value = PlaybackUiState()
        releaseHold()
        syncSessionPlayer()
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    private fun resetEngines() {
        loadJob?.cancel()
        watchdogJob?.cancel()
        webNetworkJob?.cancel()
        player.stop()
        player.clearMediaItems()
        if (_state.value.isWeb) web.stop()
        currentInfo = null
    }

    fun savePosition(finished: Boolean = false) {
        // After an error the player may be empty: its position (0) would replace the saved one.
        if (_state.value.error != null) return
        positions.save(_state.value, activePlayer, finished)
        watchTime.save()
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

    private fun logError(stage: String, error: Throwable, message: String, details: String = "") {
        val url = _state.value.url
        scope.launch {
            errorLog.insert(
                ErrorLogEntry(
                    time = System.currentTimeMillis(),
                    videoUrl = url,
                    stage = stage,
                    message = message,
                    stackTrace = error.stackTraceToString() + details,
                )
            )
        }
    }
}
