@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.notifications

import xyz.jeng.jengtube.i18n.tr

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.db.UploadNotification
import xyz.jeng.jengtube.notifications.UploadChecker
import xyz.jeng.jengtube.ui.account.SignInPrompt
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.MainTopBar
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.Thumbnail
import java.time.Duration
import java.time.Instant

/** New uploads from subscribed channels. Opening the tab marks them read. */
@Composable
fun NotificationsScreen(onPlay: (VideoItem) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val account by container.account.state.collectAsStateWithLifecycle()

    Scaffold(topBar = { MainTopBar(onSearch, onSettings) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (account !is AccountState.SignedIn) {
                SignInPrompt(
                    title = tr("New videos from your channels"),
                    body = tr("Sign in with Google and JengTube checks your subscriptions every couple of hours, and lets you know when they upload."),
                )
            } else {
                NotificationsList(onPlay)
            }
        }
    }
}

@Composable
private fun NotificationsList(onPlay: (VideoItem) -> Unit) {
            val context = LocalContext.current
            val container = context.appContainer
            val itemsFlow = remember { container.uploadNotifications.all() }
            val items by itemsFlow.collectAsStateWithLifecycle(initialValue = null)
            val scope = rememberCoroutineScope()
            var refreshing by remember { mutableStateOf(false) }
            // Unread when the tab was opened: their dots stay while you look.
            var unreadAtOpen by remember { mutableStateOf<Set<String>?>(null) }

            fun refresh() {
                if (refreshing) return
                refreshing = true
                scope.launch {
                    runCatching { UploadChecker.check(context, notify = false) }
                        .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                    refreshing = false
                }
            }

            LaunchedEffect(items == null) {
                val list = items ?: return@LaunchedEffect
                if (unreadAtOpen == null) unreadAtOpen = list.filterNot { it.read }.map { it.videoId }.toSet()
                // Never checked yet (just signed in): check now instead of waiting for the background job.
                if (!container.settings.uploadsChecked()) refresh()
            }
            DisposableEffect(Unit) {
                onDispose { scope.launch { container.uploadNotifications.markAllRead() } }
            }
            LaunchedEffect(Unit) { container.uploadNotifications.markAllRead() }

            PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refresh() }, modifier = Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize()) {
                    val list = items.orEmpty()
                    if (list.isEmpty()) {
                        item {
                            Box(Modifier.fillParentMaxSize()) {
                                MessageBox(
                                    if (refreshing) tr("Checking your channels…") else tr("No new videos"),
                                    tr("New uploads from channels you subscribe to show up here. Pull down to check now."),
                                )
                            }
                        }
                    }
                    items(list, key = { it.videoId }) { upload ->
                        NotificationRow(upload, unread = unreadAtOpen?.contains(upload.videoId) == true) {
                            onPlay(upload.toVideoItem())
                        }
                    }
                }
            }
}

@Composable
private fun NotificationRow(upload: UploadNotification, unread: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 16.dp).size(6.dp).background(if (unread) Color(0xFF3EA6FF) else Color.Transparent, CircleShape))
        Spacer(Modifier.width(6.dp))
        Avatar(upload.channelAvatarUrl, size = 40, name = upload.channelName)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${upload.channelName} uploaded: ${upload.title}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                ago(upload.publishedAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Thumbnail(upload.thumbnailUrl, 0, false, Modifier.width(120.dp), corner = 8)
    }
}

private fun UploadNotification.toVideoItem() = VideoItem(
    url = url,
    id = videoId,
    title = title,
    thumbnailUrl = thumbnailUrl,
    channelName = channelName,
    channelUrl = null,
    channelAvatarUrl = channelAvatarUrl,
    viewCount = -1,
    durationSeconds = -1,
    uploadedText = ago(publishedAt),
    isLive = false,
)

private fun ago(epochMillis: Long): String {
    val seconds = Duration.between(Instant.ofEpochMilli(epochMillis), Instant.now()).seconds.coerceAtLeast(0)
    return when {
        seconds < 3600 -> tr("%d min ago", (seconds / 60).coerceAtLeast(1))
        seconds < 86_400 -> tr("%d h ago", seconds / 3600)
        else -> tr("%d d ago", seconds / 86_400)
    }
}
