package xyz.jeng.jengtube.player.web

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * A Media3 [Player] whose "engine" is the <video> element inside the YouTube web page.
 * This lets the same MediaSession (notification, lock screen, headset buttons, PiP) drive
 * the web fallback exactly like the native ExoPlayer.
 */
class WebViewPlayer(
    looper: Looper,
    private val runJs: (String) -> Unit,
) : SimpleBasePlayer(looper) {

    private var mediaItem: MediaItem? = null
    private var paused = true
    private var positionMs = 0L
    private var durationMs = C.TIME_UNSET
    private var ended = false
    private var buffering = true
    private var speed = 1f

    /**
     * Whether the app or you asked for playback: unlike the page's own paused state, Chromium pausing
     * the video by itself doesn't change it. A page that flips between play and pause while stuck kept
     * resetting the "stuck" count (#49).
     */
    var wantsToPlay = false
        private set

    /**
     * Whether the page's video has loaded anything at all (HTML readyState above HAVE_NOTHING). A page
     * stuck with nothing loaded is reloaded sooner (#51).
     */
    var pageHasData = false
        private set

    /** The position the page last reported, without extrapolation. */
    val pagePositionMs: Long get() = positionMs

    private val commands = Player.Commands.Builder()
        .addAll(
            COMMAND_PLAY_PAUSE,
            COMMAND_PREPARE,
            COMMAND_STOP,
            COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            COMMAND_SEEK_TO_DEFAULT_POSITION,
            COMMAND_SEEK_BACK,
            COMMAND_SEEK_FORWARD,
            COMMAND_SET_SPEED_AND_PITCH,
            COMMAND_GET_CURRENT_MEDIA_ITEM,
            COMMAND_GET_TIMELINE,
            COMMAND_GET_METADATA,
            COMMAND_RELEASE,
        )
        .build()

    fun setMedia(item: MediaItem?) {
        mediaItem = item
        paused = item == null
        wantsToPlay = item != null
        positionMs = 0
        pageHasData = false
        durationMs = C.TIME_UNSET
        ended = false
        buffering = item != null
        invalidateState()
    }

    /** Called (on the main thread) with the page's state every 500 ms. */
    fun onPageState(
        isPaused: Boolean, positionSec: Double, durationSec: Double, isEnded: Boolean, isBuffering: Boolean,
        userPaused: Boolean = false,
        readyState: Int = 0,
    ) {
        if (mediaItem == null) return
        pageHasData = readyState > 0
        paused = isPaused
        // Paused or played in the page itself (a tap on the video).
        if (userPaused) wantsToPlay = false else if (!isPaused) wantsToPlay = true
        positionMs = (positionSec * 1000).toLong()
        durationMs = if (durationSec > 0) (durationSec * 1000).toLong() else C.TIME_UNSET
        ended = isEnded
        buffering = isBuffering
        invalidateState()
    }

    override fun getState(): State {
        val item = mediaItem
        val playbackState = when {
            item == null -> STATE_IDLE
            ended -> STATE_ENDED
            buffering -> STATE_BUFFERING
            else -> STATE_READY
        }
        val builder = State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(!paused, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)

        if (item != null) {
            builder.setPlaylist(
                listOf(
                    MediaItemData.Builder(item.mediaId)
                        .setMediaItem(item)
                        .setMediaMetadata(item.mediaMetadata)
                        .setDurationUs(if (durationMs > 0) durationMs * 1000 else C.TIME_UNSET)
                        .setIsSeekable(durationMs > 0)
                        .build()
                )
            )
            val moving = playbackState == STATE_READY && !paused
            builder.setContentPositionMs(
                if (moving) PositionSupplier.getExtrapolating(positionMs, speed)
                else PositionSupplier.getConstant(positionMs)
            )
        }
        return builder.build()
    }

    /** Diagnostics: told about every play/pause request and where it came from. */
    var onCommand: ((String) -> Unit)? = null

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        onCommand?.let { report ->
            val skip = setOf("WebViewPlayer", "SimpleBasePlayer", "ForwardingSimpleBasePlayer", "QueuePlayer", "BasePlayer")
            val caller = Throwable().stackTrace.asSequence()
                .map { it.className.substringAfterLast('.').substringBefore('$') + "." + it.methodName }
                .filterNot { f -> skip.any { f.startsWith("$it.") } || f.startsWith("Handler.") || f.startsWith("Looper.") }
                .take(5).joinToString(" < ")
            report("app ${if (playWhenReady) "play" else "pause"} request from $caller")
        }
        paused = !playWhenReady
        wantsToPlay = playWhenReady
        runJs(if (playWhenReady) "window.jt && jt.play()" else "window.jt && jt.pause()")
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val target = positionMs.coerceAtLeast(0)
        this.positionMs = target
        ended = false
        runJs("window.jt && jt.seek(${target / 1000.0})")
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = playbackParameters.speed
        runJs("window.jt && jt.speed($speed)")
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        paused = true
        wantsToPlay = false
        runJs("window.jt && jt.pause()")
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
}
