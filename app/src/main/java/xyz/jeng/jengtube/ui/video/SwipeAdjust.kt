package xyz.jeng.jengtube.ui.video

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

enum class SwipeZone { NONE, BRIGHTNESS, VOLUME }

/**
 * Brightness and volume from swipes on the fullscreen player. Brightness only applies to this
 * window (the phone's own setting is left alone) and goes back to normal when you leave fullscreen.
 */
class SwipeAdjustState(private val activity: Activity?, private val audio: AudioManager?) {
    var zone by mutableStateOf(SwipeZone.NONE)
        private set
    /** 0..1 */
    var level by mutableFloatStateOf(0f)
        private set

    fun begin(newZone: SwipeZone) {
        zone = newZone
        level = when (newZone) {
            SwipeZone.BRIGHTNESS -> currentBrightness()
            SwipeZone.VOLUME -> audio?.let {
                it.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            } ?: 0f
            SwipeZone.NONE -> 0f
        }
    }

    fun change(delta: Float) {
        level = (level + delta).coerceIn(0f, 1f)
        when (zone) {
            SwipeZone.BRIGHTNESS -> activity?.window?.let { w ->
                w.attributes = w.attributes.apply { screenBrightness = level.coerceAtLeast(0.01f) }
            }
            SwipeZone.VOLUME -> audio?.let {
                val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                it.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt(), 0)
            }
            SwipeZone.NONE -> Unit
        }
    }

    fun end() {
        zone = SwipeZone.NONE
    }

    /** Back to the phone's own brightness. */
    fun resetBrightness() {
        activity?.window?.let { w ->
            if (w.attributes.screenBrightness >= 0f) {
                w.attributes = w.attributes.apply { screenBrightness = -1f }
            }
        }
    }

    private fun currentBrightness(): Float {
        val own = activity?.window?.attributes?.screenBrightness ?: -1f
        if (own >= 0f) return own
        val resolver = activity?.contentResolver
        val system = if (resolver == null) 128
        else runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        return (system / 255f).coerceIn(0f, 1f)
    }
}

@Composable
fun rememberSwipeAdjust(fullscreen: Boolean): SwipeAdjustState {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val state = remember(activity) {
        SwipeAdjustState(activity, context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
    }
    // Leaving fullscreen (or the player) gives the screen its normal brightness back.
    DisposableEffect(fullscreen) { onDispose { state.resetBrightness() } }
    return state
}

/** "☀ 60 %" / "🔊 40 %" in the middle of the player while swiping. */
@Composable
fun SwipeIndicator(state: SwipeAdjustState, modifier: Modifier = Modifier) {
    if (state.zone == SwipeZone.NONE) return
    Column(
        modifier
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            if (state.zone == SwipeZone.BRIGHTNESS) Icons.Filled.Brightness6 else Icons.AutoMirrored.Filled.VolumeUp,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(28.dp),
        )
        Text("${(state.level * 100).roundToInt()} %", color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
        LinearProgressIndicator(
            progress = { state.level },
            color = Color.White,
            trackColor = Color.White.copy(alpha = 0.3f),
            modifier = Modifier.width(96.dp),
        )
    }
}
