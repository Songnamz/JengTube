@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.i18n.tr
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.player.PlayingPlaylist
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.VideoRow
import xyz.jeng.jengtube.ui.theme.JengRed
import xyz.jeng.jengtube.ui.theme.Surface2

private fun PlayingPlaylist.position(): String = when {
    loading -> tr("Loading…")
    failed -> tr("YouTube has no mix for this video")
    // A mix goes on forever: its length says nothing.
    isMix -> tr("Mix")
    else -> "${index + 1} / ${items.size}" + if (more != null) "+" else ""
}

/** Under the video page while a playlist or mix plays: what's next. Tap for the whole list. */
@Composable
fun PlaylistBar(controller: PlaybackController, state: PlaybackUiState) {
    val playlist = state.playlist ?: return
    var open by remember { mutableStateOf(false) }
    if (open) PlaylistSheet(controller, state, playlist) { open = false }
    Row(
        Modifier
            .fillMaxWidth()
            .background(Surface2)
            .clickable(enabled = !playlist.loading && !playlist.failed) { open = true }
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (playlist.isMix) Icons.Filled.Sensors else Icons.AutoMirrored.Outlined.PlaylistPlay,
            null,
            Modifier.size(22.dp),
            tint = JengRed,
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            val next = playlist.next
            Text(
                if (next != null) tr("Next: %s", next.title) else playlist.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (next != null) playlist.title + " · " + playlist.position() else playlist.position(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (playlist.failed) {
            IconButton(onClick = controller::leavePlaylist) { Icon(Icons.Filled.Close, tr("Close")) }
        } else {
            IconButton(onClick = { open = true }, enabled = !playlist.loading) { Icon(Icons.Filled.KeyboardArrowUp, tr("Show all")) }
        }
    }
}

@Composable
private fun PlaylistSheet(controller: PlaybackController, state: PlaybackUiState, playlist: PlayingPlaylist, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(playlist.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    playlist.position(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // A mix has no end to loop from, and is already mixed.
            if (!playlist.isMix) {
                Toggle(Icons.Filled.Repeat, tr("Loop playlist"), playlist.loop) { controller.setPlaylistLoop(!playlist.loop) }
                Toggle(Icons.Filled.Shuffle, tr("Shuffle"), playlist.shuffled) { controller.setPlaylistShuffle(!playlist.shuffled) }
            }
            IconButton(onClick = { onDismiss(); controller.leavePlaylist() }) { Icon(Icons.Filled.Close, tr("Leave playlist")) }
        }
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (playlist.index - 1).coerceAtLeast(0))
        val nearEnd by remember {
            derivedStateOf {
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                last >= listState.layoutInfo.totalItemsCount - 4
            }
        }
        LaunchedEffect(nearEnd, playlist.items.size) { if (nearEnd) controller.extendPlaylist() }
        LazyColumn(state = listState) {
            items(playlist.items, key = { it.id }) { item ->
                Box(Modifier.background(if (item.id == state.videoId) Color.White.copy(alpha = 0.12f) else Color.Transparent)) {
                    VideoRow(item) { controller.play(item.url, item, keepPlaylist = true) }
                }
            }
            if (playlist.more != null) item { LoadingBox(Modifier.fillMaxWidth().padding(16.dp)) }
        }
    }
}

@Composable
private fun Toggle(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, label, tint = if (on) JengRed else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
