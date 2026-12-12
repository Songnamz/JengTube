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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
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
        var onSwipeDown by mutableStateOf<(() -> Unit)?>(null)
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
fun WebPlayerSlot(
    priority: Int,
    modifier: Modifier = Modifier,
    onSwipeDown: (() -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val slots = LocalWebSlots.current
    val entry = remember(priority) { WebSlots.Entry(priority) }
    DisposableEffect(entry) {
        slots.entries.add(entry)
        onDispose { slots.entries.remove(entry) }
    }
    SideEffect {
        entry.overlay = overlay
        entry.onSwipeDown = onSwipeDown
    }
    Box(modifier.onGloballyPositioned { entry.bounds = it.boundsInRoot().takeIf { r -> r.width > 0 && r.height > 0 } })
}

/**
 * Place once, last in the root Box, so it draws above the screens.
 *
 * The page keeps the size it had on the video page and is only drawn smaller in the mini player
 * and PiP: resizing it makes YouTube's page redo its layout (a stutter, sometimes a pause).
 */
@Composable
fun WebPlayerHost(webView: WebView, slots: WebSlots) {
    val active = slots.active
    val bounds = active?.bounds
    val density = LocalDensity.current
    // Size of the page on the video page, kept for the mini player / PiP.
    val pageSize = remember { mutableStateOf<Size?>(null) }
    if (active?.priority == WebSlots.PAGE && bounds != null) {
        SideEffect { pageSize.value = bounds.size }
    }
    val onSwipeDown by rememberUpdatedState(active?.onSwipeDown)

    // No slot on screen (e.g. a full-screen page without the mini player): stay attached and
    // "visible" at 1dp so it keeps playing smoothly. Same tree either way, so the WebView is never re-attached.
    val onePx = with(density) { 1.dp.toPx() }
    val box = bounds ?: Rect(0f, 0f, onePx, onePx)
    val layoutSize = when {
        bounds == null -> pageSize.value ?: box.size
        active?.priority == WebSlots.PAGE -> bounds.size
        else -> pageSize.value ?: bounds.size
    }
    val scale = minOf(box.width / layoutSize.width, box.height / layoutSize.height)
    val swipeThreshold = with(density) { 24.dp.toPx() }
    val swipeDistance = with(density) { 72.dp.toPx() }

    Box(
        with(density) {
            Modifier
                .offset { IntOffset(box.left.roundToInt(), box.top.roundToInt()) }
                .size(box.width.toDp(), box.height.toDp())
        }
            .clipToBounds()
            // Swipe down over the page minimizes; taps and other gestures still reach the page.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var total = Offset.Zero
                    var swiping = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (event.changes.size > 1) break // pinch etc.
                        total += change.positionChange()
                        if (!swiping && onSwipeDown != null && total.y > swipeThreshold && total.y > abs(total.x) * 2) swiping = true
                        if (swiping) change.consume()
                    }
                    if (swiping && total.y > swipeDistance) onSwipeDown?.invoke()
                }
            },
    ) {
        Box(
            with(density) {
                Modifier
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .requiredSize(layoutSize.width.toDp(), layoutSize.height.toDp())
            }.graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = (box.width - layoutSize.width * scale) / 2
                translationY = (box.height - layoutSize.height * scale) / 2
            },
        ) {
            WebPlayerSurface(webView, Modifier.fillMaxSize())
        }
        if (bounds != null) active?.overlay?.invoke(this)
    }
}
