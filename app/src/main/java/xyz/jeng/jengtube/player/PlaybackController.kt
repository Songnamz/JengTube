package xyz.jeng.jengtube.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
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
import androidx.core.text.HtmlCompat
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.best
import xyz.jeng.jengtube.data.db.ErrorLogDao
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.data.db.WatchHistoryDao
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.data.toVideoItems
import xyz.jeng.jengtube.data.videoIdOf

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

data class PlaybackUiState(
    val url: String? = null,
    val videoId: String? = null,
    /** Shown while loading, from the card that was tapped. */
    val preview: VideoItem? = null,
    val details: VideoDetails? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val qualities: List<QualityOption> = emptyList(),
    val selectedQuality: QualityOption? = null,
    val captions: List<CaptionOption> = emptyList(),
    val selectedCaption: CaptionOption? = null,
    val speed: Float = 1f,
    /** True while the full video screen is shown (false = mini player). */
    val expanded: Boolean = false,
) {
    val hasVideo get() = url != null
    val title get() = details?.title ?: preview?.title.orEmpty()
    val channelName get() = details?.channelName ?: preview?.channelName.orEmpty()
    val thumbnailUrl get() = details?.thumbnailUrl ?: preview?.thumbnailUrl
}

/**
 * Owns the single app-wide ExoPlayer and everything about the current video. Lives as long as
 * the process, so playback survives the activity going away (background play / PiP).
 * All methods must be called on the main thread.
 */
class PlaybackController(
    private val context: Context,
    private val repo: YoutubeRepository,
    private val settings: SettingsRepository,
    private val watchHistory: WatchHistoryDao,
    private val errorLog: ErrorLogDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var currentInfo: StreamInfo? = null

    val player: ExoPlayer by lazy { createPlayer() }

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
                _state.update { it.copy(error = message, loading = false) }
                logError("playback", error, message)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) savePosition(finished = true)
            }
        })

        // Periodically persist the resume position.
        scope.launch {
            while (isActive) {
                delay(10_000)
                if (exo.isPlaying) savePosition()
            }
        }
        return exo
    }

    fun setExpanded(expanded: Boolean) = _state.update { it.copy(expanded = expanded) }

    fun play(url: String, preview: VideoItem? = null) {
        val videoId = videoIdOf(url)
        if (videoId != null && videoId == _state.value.videoId && _state.value.error == null) {
            setExpanded(true)
            if (!player.isPlaying) player.play()
            return
        }
        savePosition()
        loadJob?.cancel()
        player.stop()
        player.clearMediaItems()
        currentInfo = null
        _state.value = PlaybackUiState(url = url, videoId = videoId, preview = preview, loading = true, expanded = true)
        startService()

        loadJob = scope.launch {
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

                val resumeAt = videoId?.let { watchHistory.get(it) }?.positionMs
                    ?.takeIf { pos -> !details.isLive && pos > 10_000 && pos < details.durationSeconds * 1000 - 15_000 }
                    ?: 0L

                val source = withContext(Dispatchers.IO) {
                    MediaSourceBuilder.build(info, quality?.stream, StreamSelector.bestAudio(info), captions, info.toMetadata())
                }
                player.setMediaSource(source, resumeAt)
                player.prepare()
                player.playWhenReady = true
                player.setPlaybackSpeed(_state.value.speed)
                applyCaption(null)
                _state.update { it.copy(loading = false) }

                if (videoId != null) {
                    watchHistory.upsert(
                        WatchHistoryEntry(
                            videoId = videoId,
                            url = url,
                            title = details.title,
                            channelName = details.channelName,
                            thumbnailUrl = details.thumbnailUrl,
                            durationSeconds = details.durationSeconds,
                            positionMs = resumeAt,
                            watchedAt = System.currentTimeMillis(),
                        )
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = rootMessage(e)
                _state.update { it.copy(loading = false, error = message) }
                logError("extraction", e, message)
            }
        }
    }

    fun retry() {
        val url = _state.value.url ?: return
        val preview = _state.value.preview
        _state.update { it.copy(videoId = null) } // force a full reload with fresh stream URLs
        play(url, preview)
    }

    fun selectQuality(option: QualityOption) {
        val info = currentInfo ?: return
        if (option == _state.value.selectedQuality) return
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
        player.playbackParameters = PlaybackParameters(speed)
    }

    /** Temporary speed for long-press, without changing the remembered speed. */
    fun setTemporarySpeed(speed: Float?) {
        player.playbackParameters = PlaybackParameters(speed ?: _state.value.speed)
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
            // Tracks not known yet (still preparing): fall back to a language preference.
            builder.setPreferredTextLanguage(option.languageTag)
        }
        player.trackSelectionParameters = builder.build()
    }

    /** Closes the mini player. */
    fun stop() {
        savePosition()
        loadJob?.cancel()
        player.stop()
        player.clearMediaItems()
        currentInfo = null
        _state.value = PlaybackUiState()
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    fun savePosition(finished: Boolean = false) {
        val videoId = _state.value.videoId ?: return
        if (_state.value.loading) return
        val position = if (finished) 0L else player.currentPosition
        scope.launch { watchHistory.updatePosition(videoId, position, System.currentTimeMillis()) }
    }

    private fun startService() {
        try {
            context.startService(Intent(context, PlaybackService::class.java))
        } catch (e: Exception) {
            // Starting from the background is not allowed; the service starts with the next foreground play.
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
