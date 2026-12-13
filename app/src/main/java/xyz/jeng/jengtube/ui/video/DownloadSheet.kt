@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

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

fun qualityText(entry: DownloadEntry) = if (entry.audioOnly) tr("Audio only") else entry.quality

/** Where the file is, in words. */
fun placeText(entry: DownloadEntry) =
    if (entry.filePath?.startsWith("content://") == true) tr("Music/JengTube on your phone") else tr("In JengTube (You → Downloads)")

/**
 * Pick a quality to save the current video. A video can have one video download and one audio
 * download at the same time; both are listed here with their progress and a delete button.
 */
@Composable
fun DownloadSheet(controller: PlaybackController, state: PlaybackUiState, onDismiss: () -> Unit) {
    val downloads = LocalContext.current.appContainer.downloads
    val videoId = state.videoId ?: return
    val entriesFlow = remember(videoId) { downloads.observe(videoId) }
    val entries by entriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val options = remember(videoId, state.details) { controller.downloadOptions() }
    val itemColors = ListItemDefaults.colors(containerColor = Color.Transparent)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp).verticalScroll(rememberScrollState())) {
            Text(tr("Download"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            entries.forEach { e -> SavedEntry(e, itemColors) }
            if (entries.isNotEmpty()) {
                Text(
                    tr("Save (a new video quality replaces the saved video):"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            options.forEach { option ->
                val audio = option.quality == Downloads.AUDIO
                val saved = entries.firstOrNull { it.audioOnly == audio && it.quality == option.quality && (it.isDone || it.isActive) }
                ListItem(
                    headlineContent = { Text(option.label) },
                    supportingContent = when {
                        saved?.isDone == true -> { { Text(tr("Saved")) } }
                        saved != null -> { { Text(tr("Downloading…")) } }
                        else -> sizeText(option.size).takeIf { it.isNotEmpty() }?.let { { Text(tr("About %s", it)) } }
                    },
                    leadingContent = { Icon(if (audio) Icons.Outlined.Headphones else Icons.Outlined.Movie, null) },
                    trailingContent = { if (saved?.isDone == true) Icon(Icons.Outlined.DownloadDone, null) },
                    colors = itemColors,
                    modifier = Modifier.clickable(enabled = saved == null) {
                        controller.download(option.quality)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun SavedEntry(e: DownloadEntry, itemColors: androidx.compose.material3.ListItemColors) {
    val downloads = LocalContext.current.appContainer.downloads
    val kind = if (e.audioOnly) tr("Audio") else tr("Video %s", e.quality)
    when {
        e.isDone -> ListItem(
            headlineContent = { Text(tr("%s saved", kind)) },
            supportingContent = { Text(listOf(sizeText(e.bytesTotal), placeText(e)).filter { it.isNotEmpty() }.joinToString(" · ")) },
            leadingContent = { Icon(Icons.Outlined.DownloadDone, null) },
            trailingContent = {
                androidx.compose.material3.IconButton(onClick = { downloads.delete(e.downloadId) }) { Icon(Icons.Outlined.Delete, tr("Delete")) }
            },
            colors = itemColors,
        )
        e.isActive -> ListItem(
            headlineContent = {
                Text(if (e.status == DownloadEntry.QUEUED) tr("%s · waiting…", kind) else "$kind · ${(e.progress * 100).toInt()}%")
            },
            supportingContent = { LinearProgressIndicator(progress = { e.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) },
            leadingContent = { Icon(if (e.audioOnly) Icons.Outlined.Headphones else Icons.Outlined.Movie, null) },
            trailingContent = {
                androidx.compose.material3.IconButton(onClick = { downloads.delete(e.downloadId) }) { Icon(Icons.Outlined.Delete, tr("Cancel")) }
            },
            colors = itemColors,
        )
        else -> ListItem(
            headlineContent = { Text(tr("%s · download failed", kind)) },
            supportingContent = { Text((e.error ?: tr("Unknown error")) + "\n" + tr("Tap to try again"), maxLines = 3) },
            leadingContent = { Icon(Icons.Outlined.Refresh, null) },
            trailingContent = {
                androidx.compose.material3.IconButton(onClick = { downloads.delete(e.downloadId) }) { Icon(Icons.Outlined.Delete, tr("Delete")) }
            },
            colors = itemColors,
            modifier = Modifier.clickable { downloads.retry(e.downloadId) },
        )
    }
}
