@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.DownloadEntry
import xyz.jeng.jengtube.download.Downloads
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import java.util.Locale

fun sizeText(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024L * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
    else -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
}

fun qualityText(entry: DownloadEntry) = if (entry.audioOnly) "Audio only" else entry.quality

/** Where the file is, in words. */
fun placeText(entry: DownloadEntry) =
    if (entry.filePath?.startsWith("content://") == true) "Music/JengTube on your phone" else "In JengTube (You → Downloads)"

/** Pick a quality to save the current video, or see / delete the saved copy. */
@Composable
fun DownloadSheet(controller: PlaybackController, state: PlaybackUiState, onDismiss: () -> Unit) {
    val downloads = LocalContext.current.appContainer.downloads
    val videoId = state.videoId ?: return
    val entryFlow = remember(videoId) { downloads.observe(videoId) }
    val entry by entryFlow.collectAsStateWithLifecycle(initialValue = null)
    val options = remember(videoId, state.details) { controller.downloadOptions() }
    val itemColors = ListItemDefaults.colors(containerColor = Color.Transparent)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp).verticalScroll(rememberScrollState())) {
            Text("Download", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            val e = entry
            if (e != null) {
                when {
                    e.isDone -> ListItem(
                        headlineContent = { Text("Saved on this phone") },
                        supportingContent = {
                            Text(listOf(qualityText(e), sizeText(e.bytesTotal), placeText(e)).filter { it.isNotEmpty() }.joinToString(" · "))
                        },
                        leadingContent = { Icon(Icons.Outlined.DownloadDone, null) },
                        colors = itemColors,
                    )
                    e.isActive -> Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Text(
                            if (e.status == DownloadEntry.QUEUED) "Waiting… (${qualityText(e)})"
                            else "Downloading ${qualityText(e)} · ${(e.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(progress = { e.progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    else -> ListItem(
                        headlineContent = { Text("Download failed") },
                        supportingContent = { Text(e.error ?: "Unknown error", maxLines = 3) },
                        leadingContent = { Icon(Icons.Outlined.Refresh, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable { downloads.retry(videoId) },
                    )
                }
                ListItem(
                    headlineContent = { Text(if (e.isActive) "Cancel download" else "Delete download") },
                    leadingContent = { Icon(Icons.Outlined.Delete, null) },
                    colors = itemColors,
                    modifier = Modifier.clickable { downloads.delete(videoId) },
                )
                Text(
                    "Or save it again in another quality:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            options.forEach { option ->
                ListItem(
                    headlineContent = { Text(option.label) },
                    supportingContent = sizeText(option.size).takeIf { it.isNotEmpty() }?.let { { Text("About $it") } },
                    leadingContent = { Icon(if (option.quality == Downloads.AUDIO) Icons.Outlined.Headphones else Icons.Outlined.Movie, null) },
                    colors = itemColors,
                    modifier = Modifier.clickable {
                        controller.download(option.quality)
                        onDismiss()
                    },
                )
            }
        }
    }
}
