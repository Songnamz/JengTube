@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoRow

@Composable
fun LibraryScreen(
    onPlay: (WatchHistoryEntry) -> Unit,
    onOpenPlaylist: (id: String, title: String) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val container = LocalContext.current.appContainer
    val historyFlow = remember { container.watchHistory.all() }
    val history by historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val accountState by container.account.state.collectAsStateWithLifecycle()
    val signedIn = accountState is xyz.jeng.jengtube.account.AccountState.SignedIn
    var playlists by remember { mutableStateOf<List<xyz.jeng.jengtube.account.Playlist>>(emptyList()) }
    LaunchedEffect(signedIn) {
        playlists = if (signedIn) runCatching { container.account.api.myPlaylists() }.getOrDefault(emptyList()) else emptyList()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library") },
                actions = {
                    if (history.isNotEmpty()) {
                        IconButton(onClick = { scope.launch { container.watchHistory.clear() } }) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear history")
                        }
                    }
                    IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, contentDescription = "Search") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
                },
            )
        },
    ) { padding ->
        run {
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = 4.dp)) {
                if (signedIn) {
                    item {
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text("Liked videos") },
                            leadingContent = { Icon(Icons.Outlined.ThumbUp, null) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                            modifier = Modifier.clickable { onOpenPlaylist(LIKED, "Liked videos") },
                        )
                    }
                    items(playlists, key = { "pl-" + it.id }) { playlist ->
                        androidx.compose.material3.ListItem(
                            headlineContent = { Text(playlist.title, maxLines = 1) },
                            supportingContent = { Text("${playlist.count} videos") },
                            leadingContent = { Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                            modifier = Modifier.clickable { onOpenPlaylist(playlist.id, playlist.title) },
                        )
                    }
                }
                if (history.isEmpty()) {
                    item {
                        MessageBox(
                            "No watch history yet",
                            "Videos you watch show up here, and continue where you left off.",
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        )
                    }
                }
                if (history.isNotEmpty()) item {
                    Text(
                        "History",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(history, key = { it.videoId }) { entry ->
                    val progress = if (entry.durationSeconds > 0) {
                        entry.positionMs / (entry.durationSeconds * 1000f)
                    } else null
                    VideoRow(
                        title = entry.title,
                        channel = entry.channelName,
                        meta = null,
                        thumbnailUrl = entry.thumbnailUrl,
                        durationSeconds = entry.durationSeconds,
                        isLive = false,
                        onClick = { onPlay(entry) },
                        progress = progress,
                        trailing = {
                            IconButton(onClick = { scope.launch { container.watchHistory.delete(entry.videoId) } }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Remove")
                            }
                        },
                    )
                }
            }
        }
    }
}
