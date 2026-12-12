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
)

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
    /** True while the full video screen is shown (false = mini player). */
    val expanded: Boolean = false,
) {
    val hasVideo get() = url != null
    val isWeb get() = mode == PlayerMode.WEB
    val title get() = details?.title ?: preview?.title.orEmpty()
    val channelName get() = details?.channelName ?: preview?.channelName.orEmpty()
    val thumbnailUrl get() = details?.thumbnailUrl ?: preview?.thumbnailUrl
}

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
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var watchdogJob: Job? = null
    private var currentInfo: StreamInfo? = null
    private var session: MediaSession? = null

    val player: ExoPlayer by lazy { createPlayer() }
    val web: WebPlayer by lazy { WebPlayer(context) }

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
                logError("playback", error, message)
                if (_state.value.isWeb) return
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
                if (playbackState == Player.STATE_ENDED) savePosition(finished = true)
            }
        })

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
        val target = activePlayer
        if (s.player !== target) s.player = target
    }

    fun setExpanded(expanded: Boolean) = _state.update { it.copy(expanded = expanded) }

    fun play(url: String, preview: VideoItem? = null) {
        val videoId = videoIdOf(url)
        val current = _state.value
        if (videoId != null && videoId == current.videoId && current.error == null) {
            setExpanded(true)
            if (!activePlayer.isPlaying) activePlayer.play()
            return
        }
        savePosition()
        resetEngines()
        _state.value = PlaybackUiState(url = url, videoId = videoId, preview = preview, loading = true, expanded = true)
        syncSessionPlayer()
        startService()

        loadJob = scope.launch {
            if (videoId != null && fallbacks.contains(videoId)) {
                startWeb(reason = null)
                loadDetailsQuietly(url)
            } else {
                loadNative(url, videoId)
            }
        }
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
        val nativePosition = if (player.playbackState == Player.STATE_READY) player.currentPosition else 0L
        player.stop()
        player.clearMediaItems()
        _state.update { it.copy(mode = PlayerMode.WEB, webReason = reason, error = null, loading = false) }
        syncSessionPlayer()

        val resumeAt = nativePosition.takeIf { it > 0 }
            ?: resumePositionMs(videoId, s.details?.durationSeconds ?: s.preview?.durationSeconds ?: 0, false)
        web.load(videoId, resumeAt / 1000, currentMetadata())
        web.player.playbackParameters = PlaybackParameters(_state.value.speed)
        recordHistory(videoId, s.url ?: return, resumeAt)
    }

    /** From the web player: try NewPipe again and forget this video's fallback entry. */
    fun tryNative() {
        val s = _state.value
        val url = s.url ?: return
        val videoId = s.videoId
        loadJob?.cancel()
        web.stop()
        _state.update { it.copy(mode = PlayerMode.NATIVE, webReason = null, loading = true, error = null) }
        syncSessionPlayer()
        loadJob = scope.launch {
            if (videoId != null) fallbacks.remove(videoId)
            loadNative(url, videoId)
        }
    }

    /** Details (title, related videos...) for the web player, if NewPipe can still read them. */
    private fun loadDetailsQuietly(url: String) {
        scope.launch {
            try {
                val info = repo.streamInfo(url)
                if (_state.value.url == url) _state.update { it.copy(details = info.toDetails()) }
            } catch (_: Throwable) {
            }
        }
    }

    fun retry() {
        val s = _state.value
        val url = s.url ?: return
        _state.update { it.copy(videoId = null) } // force a full reload with fresh stream URLs
        play(url, s.preview)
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
        val position = if (finished) 0L else activePlayer.currentPosition
        scope.launch { watchHistory.updatePosition(videoId, position, System.currentTimeMillis()) }
    }

    private suspend fun resumePositionMs(videoId: String?, durationSeconds: Long, isLive: Boolean): Long {
        if (videoId == null || isLive) return 0L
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
        channelAvatarUrl = uploaderAvatars.best(240),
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
    )

    private fun StreamInfo.toMetadata(): MediaMetadata = MediaMetadata.Builder()
        .setTitle(name)
        .setArtist(uploaderName)
        .setDisplayTitle(name)
        .setArtworkUri(thumbnails.best()?.let(Uri::parse))
        .build()
}
