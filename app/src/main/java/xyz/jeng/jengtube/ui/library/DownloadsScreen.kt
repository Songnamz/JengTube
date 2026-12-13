@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.library

import xyz.jeng.jengtube.i18n.tr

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
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.db.DownloadEntry
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoRow
import xyz.jeng.jengtube.ui.video.qualityText
import xyz.jeng.jengtube.ui.video.sizeText

/** Saved videos, or saved audio ([audio]), and the ones still downloading. */
@Composable
fun DownloadsScreen(audio: Boolean, onBack: () -> Unit, onPlay: (DownloadEntry) -> Unit) {
    val downloads = LocalContext.current.appContainer.downloads
    val entriesFlow = remember { downloads.all }
    val allEntries by entriesFlow.collectAsStateWithLifecycle(initialValue = null)
    val entries = allEntries?.filter { it.audioOnly == audio }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (audio) tr("Downloaded audio") else tr("Downloaded videos")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
            )
        },
    ) { padding ->
        val list = entries
        if (list != null && list.isEmpty()) {
            MessageBox(
                if (audio) tr("No audio downloads") else tr("No video downloads"),
                if (audio) tr("Tap Download under a video and choose Audio only. It's saved in Music/JengTube.")
                else tr("Tap Download under a video to watch it without internet."),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
            return@Scaffold
        }
        val playback = LocalContext.current.appContainer.playback
        val finished = list.orEmpty().filter { it.isDone }.distinctBy { it.videoId }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (finished.size > 1) {
                item {
                    PlayAllRow { shuffle ->
                        val items = finished.map { d ->
                            VideoItem(
                                url = d.url, id = d.videoId, title = d.title, thumbnailUrl = d.thumbnailUrl,
                                channelName = d.channelName, channelUrl = null, channelAvatarUrl = null, viewCount = -1,
                                durationSeconds = d.durationSeconds, uploadedText = null, isLive = false,
                            )
                        }
                        playback.playAll(items, shuffle, preferAudio = audio)
                    }
                }
            }
            items(list.orEmpty(), key = { it.downloadId }) { entry ->
                Column {
                    VideoRow(
                        title = entry.title,
                        channel = entry.channelName,
                        meta = when {
                            entry.isDone && entry.filePath?.startsWith("content://") == true ->
                                listOf(qualityText(entry), sizeText(entry.bytesTotal)).filter { it.isNotEmpty() }.joinToString(" · ") +
                                    "\n" + tr("Saved in Music/JengTube")
                            entry.isDone -> listOf(qualityText(entry), sizeText(entry.bytesTotal)).filter { it.isNotEmpty() }.joinToString(" · ")
                            entry.status == DownloadEntry.QUEUED -> tr("Waiting…")
                            entry.isActive -> tr("Downloading · %d%%", (entry.progress * 100).toInt())
                            else -> tr("Failed: %s", entry.error ?: tr("unknown error"))
                        },
                        thumbnailUrl = entry.thumbnailUrl,
                        durationSeconds = entry.durationSeconds,
                        isLive = false,
                        onClick = { if (entry.isDone) onPlay(entry) else if (entry.status == DownloadEntry.FAILED) downloads.retry(entry.downloadId) },
                        trailing = {
                            Column {
                                if (entry.status == DownloadEntry.FAILED) {
                                    IconButton(onClick = { downloads.retry(entry.downloadId) }) { Icon(Icons.Outlined.Refresh, tr("Retry")) }
                                }
                                IconButton(onClick = { downloads.delete(entry.downloadId) }) {
                                    Icon(Icons.Outlined.Delete, if (entry.isActive) tr("Cancel") else tr("Delete"))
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
