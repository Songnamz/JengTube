package xyz.jeng.jengtube.ui.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/**
 * Removing a view that has focus makes Android look for another one to focus, right in the middle of
 * Compose applying its changes: that search measures lists and crashes (#41). The web page took focus
 * when touched. Taps still work without it.
 */
private fun android.view.ViewGroup.neverTakeFocus() {
    isFocusable = false
    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
}

/** The video picture. Controls are drawn separately in Compose. */
@Composable
/** [showSubtitles]: false while the app draws the captions itself (two languages stacked). */
fun PlayerSurface(player: Player, modifier: Modifier = Modifier, zoom: Boolean = false, showSubtitles: Boolean = true) {
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                neverTakeFocus()
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setKeepContentOnPlayerReset(true)
                this.player = player
            }
        },
        update = { view ->
            if (view.player !== player) view.player = player
            view.resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            view.subtitleView?.visibility = if (showSubtitles) android.view.View.VISIBLE else android.view.View.GONE
        },
        onRelease = { view -> view.player = null },
        modifier = modifier,
    )
}

/**
 * Play/pause button. While another app has the sound (an alarm, say) the video is paused though it's
 * still meant to play: the button then asks for the sound back instead of pausing.
 */
fun Player.togglePlay() {
    when {
        !playWhenReady -> play()
        playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> {
            pause() // play() alone may do nothing: it's already meant to play
            play()
        }
        else -> pause()
    }
}

@Stable
class PlayerProgress {
    var isPlaying by mutableStateOf(false)
    var playWhenReady by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var bufferedFraction by mutableFloatStateOf(0f)
    var aspectRatio by mutableFloatStateOf(16f / 9f)
}

/** Observes the player and polls its position for the UI. */
@Composable
fun rememberPlayerProgress(player: Player): PlayerProgress {
    val progress = remember(player) { PlayerProgress() }
    fun sync() {
        progress.isPlaying = player.isPlaying
        progress.playWhenReady = player.playWhenReady &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        progress.buffering = player.playbackState == Player.STATE_BUFFERING
        progress.ended = player.playbackState == Player.STATE_ENDED
        progress.position = player.currentPosition.coerceAtLeast(0)
        progress.duration = player.duration.takeIf { it > 0 } ?: 0L
        progress.bufferedFraction = if (progress.duration > 0) {
            (player.bufferedPosition.toFloat() / progress.duration).coerceIn(0f, 1f)
        } else 0f
        val size = player.videoSize
        if (size.width > 0 && size.height > 0) {
            progress.aspectRatio = size.width * size.pixelWidthHeightRatio / size.height
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sync()
        }
        player.addListener(listener)
        sync()
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            sync()
            delay(250)
        }
    }
    return progress
}

/** Shows the app-wide web player WebView, moving it here from wherever it was attached before. */
@Composable
fun WebPlayerSurface(webView: android.webkit.WebView, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            android.widget.FrameLayout(context).apply {
                neverTakeFocus()
                (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                addView(webView)
            }
        },
        update = { frame ->
            if (webView.parent !== frame) {
                (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                frame.addView(webView)
            }
        },
        onRelease = { frame -> frame.removeView(webView) },
        modifier = modifier,
    )
}
