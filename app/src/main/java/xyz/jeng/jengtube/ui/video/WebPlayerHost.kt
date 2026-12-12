package xyz.jeng.jengtube.ui.video

import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The web player's WebView is never removed from the window while a web video plays: moving
 * it between screens (detach/attach) makes Chromium throttle the page and rebuild the video
 * surface, which is what made playback lag when minimizing or entering PiP. Instead, screens
 * place [WebPlayerSlot] placeholders, and one [WebPlayerHost] at the root moves and resizes the
 * WebView over the highest-priority slot on screen.
 */
@Stable
class WebSlots {
    @Stable
    class Entry(val priority: Int) {
        var bounds by mutableStateOf<Rect?>(null)
        var overlay by mutableStateOf<(@Composable BoxScope.() -> Unit)?>(null)
    }

    internal val entries = mutableStateListOf<Entry>()

    val active: Entry?
        get() = entries.filter { it.bounds != null }.maxByOrNull { it.priority }

    companion object {
        const val MINI = 1
        const val PAGE = 2
        const val PIP = 3
    }
}

val LocalWebSlots = staticCompositionLocalOf { WebSlots() }

/** Marks where the web video should appear. [overlay] is drawn on top of the video there. */
@Composable
fun WebPlayerSlot(priority: Int, modifier: Modifier = Modifier, overlay: (@Composable BoxScope.() -> Unit)? = null) {
    val slots = LocalWebSlots.current
    val entry = remember(priority) { WebSlots.Entry(priority) }
    DisposableEffect(entry) {
        slots.entries.add(entry)
        onDispose { slots.entries.remove(entry) }
    }
    SideEffect { entry.overlay = overlay }
    Box(modifier.onGloballyPositioned { entry.bounds = it.boundsInRoot().takeIf { r -> r.width > 0 && r.height > 0 } })
}

/** Place once, last in the root Box, so it draws above the screens. */
@Composable
fun WebPlayerHost(webView: WebView, slots: WebSlots) {
    val active = slots.active
    val bounds = active?.bounds
    val density = LocalDensity.current
    val placement = if (bounds != null) {
        with(density) {
            Modifier
                .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                .size(bounds.width.toDp(), bounds.height.toDp())
        }
    } else {
        // No slot on screen (e.g. a full-screen page without the mini player): stay attached and "visible" at 1dp so it keeps playing smoothly.
        Modifier.size(1.dp)
    }
    Box(placement.clipToBounds()) {
        WebPlayerSurface(webView, Modifier.fillMaxSize())
        active?.overlay?.invoke(this)
    }
}
