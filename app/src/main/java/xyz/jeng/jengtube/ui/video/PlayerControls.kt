@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.delay
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.ui.theme.JengRed

/**
 * The full player: picture plus YouTube-style gestures.
 * Tap = show/hide controls, double-tap left/right = -/+10 s, long-press = 2x while held,
 * swipe down = collapse to the mini player.
 */
@Composable
fun PlayerBox(
    controller: PlaybackController,
    state: PlaybackUiState,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.isWeb) {
        WebPlayerBox(controller, state, fullscreen, onToggleFullscreen, onCollapse, modifier)
        return
    }
    val player = controller.player
    val progress = rememberPlayerProgress(player)
    var controlsVisible by remember { mutableStateOf(true) }
    var seekFlash by remember { mutableIntStateOf(0) } // -1 back, +1 forward
    var seekFlashKey by remember { mutableIntStateOf(0) }
    var fastForwarding by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val collapseThreshold = with(LocalDensity.current) { 96.dp.toPx() }
    val swipe = rememberSwipeAdjust(fullscreen)

    LaunchedEffect(controlsVisible, progress.isPlaying, seekFlashKey) {
        if (controlsVisible && progress.isPlaying) {
            delay(3_000)
            controlsVisible = false
        }
    }
    LaunchedEffect(seekFlashKey) {
        if (seekFlash != 0) {
            delay(700)
            seekFlash = 0
        }
    }

    Box(
        modifier
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { offset ->
                        if (offset.x < size.width / 2f) {
                            player.seekBack()
                            seekFlash = -1
                        } else {
                            player.seekForward()
                            seekFlash = 1
                        }
                        seekFlashKey++
                    },
                    onLongPress = {
                        if (player.isPlaying) {
                            fastForwarding = true
                            controller.setTemporarySpeed(2f)
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (fastForwarding) {
                            fastForwarding = false
                            controller.setTemporarySpeed(null)
                        }
                    },
                )
            }
            .pointerInput(fullscreen) {
                var total = 0f
                // Fullscreen: swiping on the left third changes brightness, on the right third volume.
                // The middle (and the whole player when not fullscreen) minimizes / goes fullscreen.
                var zone = SwipeZone.NONE
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        total = 0f
                        zone = when {
                            !fullscreen -> SwipeZone.NONE
                            offset.x < size.width / 3f -> SwipeZone.BRIGHTNESS
                            offset.x > size.width * 2f / 3f -> SwipeZone.VOLUME
                            else -> SwipeZone.NONE
                        }
                        if (zone != SwipeZone.NONE) swipe.begin(zone)
                    },
                    onDragEnd = {
                        if (zone != SwipeZone.NONE) {
                            swipe.end()
                        } else if (total > collapseThreshold) {
                            if (fullscreen) onToggleFullscreen() else onCollapse()
                        } else if (total < -collapseThreshold && !fullscreen) {
                            onToggleFullscreen()
                        }
                    },
                    onDragCancel = { if (zone != SwipeZone.NONE) swipe.end() },
                ) { _, dragAmount ->
                    total += dragAmount
                    // A swipe the full height of the player goes from 0 to 100 %.
                    if (zone != SwipeZone.NONE) swipe.change(-dragAmount / size.height)
                }
            }
    ) {
        // With a second language on, both caption lines are drawn together at the bottom.
        PlayerSurface(player, Modifier.fillMaxSize(), showSubtitles = state.secondCaption == null)
        StackedCaptions(
            controller,
            state,
            Modifier.align(Alignment.BottomCenter).padding(bottom = if (controlsVisible) 72.dp else if (fullscreen) 32.dp else 12.dp),
        )
        SwipeIndicator(swipe, Modifier.align(Alignment.Center))

        // While extracting (or for a downloaded audio file), show the thumbnail so the screen isn't empty.
        if (state.offlineAudio && !state.loading) {
            AsyncImage(
                model = state.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (state.loading || (state.error != null && progress.duration == 0L)) {
            AsyncImage(
                model = state.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
        }

        if (state.error != null) {
            ErrorOverlay(state.error, onRetry = controller::retry, onWeb = { controller.fallbackToWeb(reason = state.error, remember = true) })
            return@Box
        }

        if (state.loading || (progress.buffering && !controlsVisible)) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).size(48.dp))
        }

        // Double-tap feedback
        if (seekFlash != 0) {
            Text(
                if (seekFlash < 0) "« 10s" else "10s »",
                color = Color.White,
                fontSize = 16.sp,
                modifier = Modifier
                    .align(if (seekFlash < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 48.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        // Long-press 2x feedback
        if (fastForwarding) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("2x", color = Color.White, fontSize = 14.sp)
                Icon(Icons.Filled.FastForward, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !fastForwarding && !state.loading,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            ControlsLayer(
                controller = controller,
                state = state,
                progress = progress,
                fullscreen = fullscreen,
                onToggleFullscreen = onToggleFullscreen,
                onCollapse = onCollapse,
                onSettings = { showSettings = true },
                onInteract = { seekFlashKey++ },
            )
        }

        if (!state.loading) {
            SkipBadge(
                controller,
                state,
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = if (controlsVisible) 84.dp else 16.dp),
            )
        }
    }

    if (showSettings) {
        PlayerSettingsSheet(controller, state) { showSettings = false }
    }
}

@Composable
private fun ControlsLayer(
    controller: PlaybackController,
    state: PlaybackUiState,
    progress: PlayerProgress,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    onSettings: () -> Unit,
    onInteract: () -> Unit,
) {
    val player = controller.player
    var dragging by remember { mutableStateOf<Float?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))) {
        Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (fullscreen) onToggleFullscreen() else onCollapse() }) {
                Icon(Icons.Outlined.KeyboardArrowDown, tr("Minimize"), tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, tr("Settings"), tint = Color.White) }
        }

        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { controller.playPrevious(); onInteract() }) {
                Icon(
                    Icons.Filled.SkipPrevious,
                    tr("Previous"),
                    tint = if (state.hasPrevious) Color.White else Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(30.dp),
                )
            }
            IconButton(onClick = { player.seekBack(); onInteract() }) {
                Icon(Icons.Outlined.Replay10, tr("Back 10 seconds"), tint = Color.White, modifier = Modifier.size(32.dp))
            }
            IconButton(
                onClick = {
                    when {
                        progress.ended -> { player.seekTo(0); player.play() }
                        player.playWhenReady -> player.pause()
                        else -> player.play()
                    }
                    onInteract()
                },
                modifier = Modifier.size(64.dp),
            ) {
                val icon = when {
                    progress.ended -> Icons.Filled.Replay
                    progress.playWhenReady -> Icons.Filled.Pause
                    else -> Icons.Filled.PlayArrow
                }
                if (progress.buffering && progress.playWhenReady) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(44.dp))
                } else {
                    Icon(icon, tr("Play or pause"), tint = Color.White, modifier = Modifier.size(52.dp))
                }
            }
            IconButton(onClick = { player.seekForward(); onInteract() }) {
                Icon(Icons.Outlined.Forward10, tr("Forward 10 seconds"), tint = Color.White, modifier = Modifier.size(32.dp))
            }
            IconButton(onClick = { controller.playNext(); onInteract() }, enabled = state.upNext != null) {
                Icon(
                    Icons.Filled.SkipNext,
                    tr("Next"),
                    tint = if (state.upNext != null) Color.White else Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(30.dp),
                )
            }
        }

        Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 12.dp)) {
            // While dragging the seek bar: a picture of where it will land.
            val drag = dragging
            val storyboard = state.details?.storyboard
            if (drag != null && storyboard != null && progress.duration > 0) {
                SeekPreview(storyboard, (drag * progress.duration).toLong(), drag, Modifier.padding(bottom = 6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = dragging?.let { (it * progress.duration).toLong() } ?: progress.position
                Text(
                    if (progress.duration > 0) "${Format.millis(shown)} / ${Format.millis(progress.duration)}" else tr("LIVE"),
                    color = Color.White,
                    fontSize = 12.sp,
                )
                val chapter = chapterAt(state.details?.chapters.orEmpty(), shown)
                if (chapter != null && chapter.title.isNotBlank()) {
                    Text(
                        "  ·  ${chapter.title}",
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                IconButton(onClick = onToggleFullscreen) {
                    Icon(
                        if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        tr("Fullscreen"),
                        tint = Color.White,
                    )
                }
            }
            if (progress.duration > 0) {
                val fraction = dragging ?: (progress.position.toFloat() / progress.duration).coerceIn(0f, 1f)
                val sliderState = remember { SliderState(fraction) }
                sliderState.value = fraction
                // Thin line and small dot like YouTube's; the 32 dp track slot keeps it easy to grab.
                Slider(
                    state = sliderState,
                    onValueChange = { dragging = it; onInteract() },
                    onValueChangeFinished = {
                        dragging?.let { player.seekTo((it * progress.duration).toLong()) }
                        dragging = null
                    },
                    thumb = {
                        // Fixed outer size, so the track doesn't move when the dot grows.
                        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(if (dragging != null) 18.dp else 12.dp).background(JengRed, CircleShape))
                        }
                    },
                    track = {
                        Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.CenterStart) {
                            Box(Modifier.fillMaxWidth().height(SeekTrackHeight).background(Color.White.copy(alpha = 0.3f)))
                            Box(Modifier.fillMaxWidth(fraction).height(SeekTrackHeight).background(JengRed))
                            SeekMarks(state.segments, state.details?.chapters.orEmpty(), progress.duration)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(bottom = if (fullscreen) 12.dp else 0.dp),
                )
            }
        }
    }
}

@Composable
private fun ErrorOverlay(message: String, onRetry: () -> Unit, onWeb: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(tr("This video couldn't play"), color = Color.White, fontSize = 16.sp)
        Text(
            message,
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp,
            maxLines = 3,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRetry) { Text(tr("Retry")) }
            Button(onClick = onWeb) { Text(tr("Web player")) }
            OutlinedButton(onClick = { copyText(context, message) }) { Text(tr("Copy"), color = Color.White) }
        }
    }
}

private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("JengTube error", text))
    Toast.makeText(context, tr("Copied"), Toast.LENGTH_SHORT).show()
}


/**
 * Web fallback: YouTube's own mobile player (with its controls) in the WebView. Only a small
 * minimize button is drawn on top so the page's controls stay usable.
 */
@Composable
private fun WebPlayerBox(
    controller: PlaybackController,
    state: PlaybackUiState,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier,
) {
    val progress = rememberPlayerProgress(controller.web.player)
    var showWebSettings by remember { mutableStateOf(false) }
    if (showWebSettings) PlayerSettingsSheet(controller, state) { showWebSettings = false }
    val minimize = { if (fullscreen) onToggleFullscreen() else onCollapse() }
    // The video itself is drawn by WebPlayerHost over this slot; the overlay rides along on top.
    WebPlayerSlot(WebSlots.PAGE, modifier.background(Color.Black), onSwipeDown = minimize) {
        if (progress.buffering && !progress.isPlaying && progress.duration == 0L) {
            AsyncImage(
                model = state.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).size(48.dp))
        }
        IconButton(
            onClick = { if (fullscreen) onToggleFullscreen() else onCollapse() },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .size(36.dp)
                .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(18.dp)),
        ) {
            Icon(Icons.Outlined.KeyboardArrowDown, tr("Minimize"), tint = Color.White)
        }
        // JengTube's own settings (YouTube's gear is hidden: its menu doesn't work in the app).
        IconButton(
            onClick = { showWebSettings = true },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .size(36.dp)
                .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(18.dp)),
        ) {
            Icon(Icons.Outlined.Settings, tr("Settings"), tint = Color.White)
        }
        SkipBadge(controller, state, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 56.dp))
    }
}
