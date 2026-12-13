package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.ui.components.Thumbnail
import xyz.jeng.jengtube.ui.theme.JengRed
import xyz.jeng.jengtube.ui.theme.Surface2

/** Collapsed player bar shown above the bottom navigation. Tap to expand. */
@Composable
fun MiniPlayer(controller: PlaybackController, state: PlaybackUiState, modifier: Modifier = Modifier) {
    val player = controller.activePlayer
    val progress = rememberPlayerProgress(player)
    Column(modifier.fillMaxWidth().background(Surface2).clickable { controller.setExpanded(true) }) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.15f))) {
            val fraction = if (progress.duration > 0) progress.position.toFloat() / progress.duration else 0f
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(JengRed))
        }
        Row(Modifier.fillMaxWidth().height(62.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.isWeb) {
                // Live video; the transparent overlay keeps taps opening the player instead of the web page.
                WebPlayerSlot(WebSlots.MINI, Modifier.width(110.dp).fillMaxHeight().background(Color.Black)) {
                    Box(Modifier.fillMaxSize().clickable { controller.setExpanded(true) })
                }
            } else {
                Thumbnail(state.thumbnailUrl, 0, false, Modifier.width(110.dp), corner = 0)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    state.channelName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { if (player.playWhenReady) player.pause() else player.play() }) {
                Icon(if (progress.playWhenReady) Icons.Filled.Pause else Icons.Filled.PlayArrow, tr("Play or pause"))
            }
            if (state.upNext != null) {
                IconButton(onClick = controller::playNext) { Icon(Icons.Filled.SkipNext, tr("Next")) }
            }
            IconButton(onClick = controller::stop, modifier = Modifier.padding(end = 4.dp)) {
                Icon(Icons.Filled.Close, tr("Close"))
            }
        }
    }
}
