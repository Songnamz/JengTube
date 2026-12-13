@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.DownloadEntry
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoRow
import xyz.jeng.jengtube.ui.video.qualityText
import xyz.jeng.jengtube.ui.video.sizeText

/** Videos saved on the phone, and the ones still downloading. */
@Composable
fun DownloadsScreen(onBack: () -> Unit, onPlay: (DownloadEntry) -> Unit) {
    val downloads = LocalContext.current.appContainer.downloads
    val entriesFlow = remember { downloads.all }
    val entries by entriesFlow.collectAsStateWithLifecycle(initialValue = null)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        val list = entries
        if (list != null && list.isEmpty()) {
            MessageBox(
                "No downloads",
                "Tap Download under a video to watch it without internet.",
                modifier = Modifier.fillMaxSize().padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(list.orEmpty(), key = { it.videoId }) { entry ->
                Column {
                    VideoRow(
                        title = entry.title,
                        channel = entry.channelName,
                        meta = when {
                            entry.isDone && entry.filePath?.startsWith("content://") == true ->
                                listOf(qualityText(entry), sizeText(entry.bytesTotal)).filter { it.isNotEmpty() }.joinToString(" · ") +
                                    "\nSaved in Music/JengTube"
                            entry.isDone -> listOf(qualityText(entry), sizeText(entry.bytesTotal)).filter { it.isNotEmpty() }.joinToString(" · ")
                            entry.status == DownloadEntry.QUEUED -> "Waiting…"
                            entry.isActive -> "Downloading · ${(entry.progress * 100).toInt()}%"
                            else -> "Failed: ${entry.error ?: "unknown error"}"
                        },
                        thumbnailUrl = entry.thumbnailUrl,
                        durationSeconds = entry.durationSeconds,
                        isLive = false,
                        onClick = { if (entry.isDone) onPlay(entry) else if (entry.status == DownloadEntry.FAILED) downloads.retry(entry.videoId) },
                        trailing = {
                            Column {
                                if (entry.status == DownloadEntry.FAILED) {
                                    IconButton(onClick = { downloads.retry(entry.videoId) }) { Icon(Icons.Outlined.Refresh, "Retry") }
                                }
                                IconButton(onClick = { downloads.delete(entry.videoId) }) {
                                    Icon(Icons.Outlined.Delete, if (entry.isActive) "Cancel" else "Delete")
                                }
                            }
                        },
                    )
                    if (entry.isActive) {
                        LinearProgressIndicator(
                            progress = { entry.progress },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
