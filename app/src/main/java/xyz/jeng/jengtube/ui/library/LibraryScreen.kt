@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.library

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import xyz.jeng.jengtube.ui.theme.Surface2
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import xyz.jeng.jengtube.account.Playlist
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.ui.account.AccountErrorDialog
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.Thumbnail
import xyz.jeng.jengtube.ui.components.VideoRow

/** How many history videos the sideways row shows before "Show all". */
private const val HISTORY_ROW_MAX = 20

/**
 * Library: History as a sideways row (with "Show all" for the full list), then Liked videos
 * and your playlists when signed in with Google.
 */
@Composable
fun LibraryScreen(
    onPlay: (WatchHistoryEntry) -> Unit,
    onOpenPlaylist: (id: String, title: String) -> Unit,
    onShowHistory: () -> Unit,
    onShowPlaylists: () -> Unit,
    onShowDownloads: (audio: Boolean) -> Unit,
    onOpenChannel: (url: String) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onShowWatchTime: () -> Unit = {},
) {
    val container = LocalContext.current.appContainer
    val historyFlow = remember { container.watchHistory.all() }
    val historyOrNull by historyFlow.collectAsStateWithLifecycle(initialValue = null)
    val history = historyOrNull.orEmpty()
    val accountState by container.account.state.collectAsStateWithLifecycle()
    val signedIn = accountState is AccountState.SignedIn
    var playlists by remember { mutableStateOf(container.account.api.cachedPlaylists().orEmpty()) }
    val email = (accountState as? AccountState.SignedIn)?.email
    LaunchedEffect(signedIn, email) {
        playlists = if (signedIn) runCatching { container.account.api.myPlaylists() }.getOrDefault(emptyList()) else emptyList()
    }

    var accountSheet by remember { mutableStateOf(false) }
    if (accountSheet) AccountSheet(onDismiss = { accountSheet = false })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("You")) },
                actions = {
                    IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, contentDescription = tr("Search")) }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = tr("Settings")) }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            // --- Profile ---
            val profile = (accountState as? AccountState.SignedIn)?.profile
            if (profile != null) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        xyz.jeng.jengtube.ui.components.Avatar(profile.avatarUrl, size = 64, name = profile.name)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(profile.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                email ?: tr("Signed in with Google"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ProfileChip(tr("Switch account")) { accountSheet = true }
                        val channelId = profile.channelId
                        if (channelId != null) {
                            ProfileChip(tr("View channel")) { onOpenChannel("https://www.youtube.com/channel/$channelId") }
                        }
                    }
                }
            }

            // --- Watch time ---
            item {
                val today by container.watchTime.today.collectAsStateWithLifecycle()
                androidx.compose.material3.ListItem(
                    headlineContent = { Text(tr("Watch time")) },
                    supportingContent = { Text(tr("Today: %s", xyz.jeng.jengtube.data.Format.watchTime(today))) },
                    leadingContent = { Icon(Icons.Outlined.BarChart, null) },
                    modifier = Modifier.clickable(onClick = onShowWatchTime),
                )
            }

            // --- History ---
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("History"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (history.isNotEmpty()) TextButton(onClick = onShowHistory) { Text(tr("Show all")) }
                }
            }
            item {
                if (historyOrNull == null) {
                    Box(Modifier.fillMaxWidth().height(150.dp))
                } else if (history.isEmpty()) {
                    Text(
                        tr("Videos you watch show up here, and continue where you left off."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(history.take(HISTORY_ROW_MAX), key = { it.videoId }) { entry ->
                            HistoryCard(entry) { onPlay(entry) }
                        }
                    }
                }
            }

            // --- Playlists: same sideways row as History ---
            if (signedIn) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("Playlists"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = onShowPlaylists) { Text(tr("Show all")) }
                    }
                }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "liked") {
                            PlaylistCard(title = tr("Liked videos"), subtitle = tr("Videos you liked"), thumbnailUrl = null, liked = true) {
                                onOpenPlaylist(LIKED, tr("Liked videos"))
                            }
                        }
                        items(playlists.take(HISTORY_ROW_MAX), key = { "pl-" + it.id }) { playlist ->
                            PlaylistCard(playlist.title, tr("%d videos", playlist.count), playlist.thumbnailUrl, count = playlist.count) {
                                onOpenPlaylist(playlist.id, playlist.title)
                            }
                        }
                    }
                }
            } else {
                item {
                    LibraryRow(
                        Icons.Outlined.AccountCircle,
                        tr("Sign in with Google"),
                        tr("See your liked videos and playlists here"),
                        modifier = Modifier.padding(top = 16.dp),
                    ) { container.account.signIn() }
                }
            }

            // --- Downloads ---
            item {
                Text(
                    tr("Downloads"),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            item {
                val downloadsFlow = remember { container.downloads.all }
                val saved by downloadsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                fun summary(list: List<xyz.jeng.jengtube.data.db.DownloadEntry>, empty: String): String {
                    val active = list.count { it.isActive }
                    val done = list.count { it.isDone }
                    return when {
                        active > 0 && done > 0 -> tr("%1\$d saved · %2\$d downloading", done, active)
                        active > 0 -> tr("%d downloading", active)
                        done > 0 -> tr("%d saved", done)
                        else -> empty
                    }
                }
                Column {
                    LibraryRow(
                        Icons.Outlined.Movie,
                        tr("Videos"),
                        summary(saved.filter { !it.audioOnly }, tr("Watch videos without internet")),
                        onClick = { onShowDownloads(false) },
                    )
                    LibraryRow(
                        Icons.Outlined.Headphones,
                        tr("Audio"),
                        summary(saved.filter { it.audioOnly }, tr("Saved in Music/JengTube")),
                        onClick = { onShowDownloads(true) },
                    )
                }
            }
        }
    }
    AccountErrorDialog()
}

@Composable
private fun HistoryCard(entry: WatchHistoryEntry, onClick: () -> Unit) {
    Column(Modifier.width(168.dp).clickable(onClick = onClick)) {
        Thumbnail(
            entry.thumbnailUrl,
            entry.durationSeconds,
            false,
            Modifier.fillMaxWidth(),
            progress = if (entry.durationSeconds > 0) entry.positionMs / (entry.durationSeconds * 1000f) else null,
            corner = 10,
        )
        Text(
            entry.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            entry.channelName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LibraryRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { Icon(icon, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun ProfileChip(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Accounts: switch, add another, or sign out of the active one. */
@Composable
private fun AccountSheet(onDismiss: () -> Unit) {
    val account = LocalContext.current.appContainer.account
    val accounts by account.accounts.collectAsStateWithLifecycle()
    val state by account.state.collectAsStateWithLifecycle()
    val current = (state as? AccountState.SignedIn)?.email ?: account.currentEmail
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(tr("Accounts"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            accounts.forEach { saved ->
                ListItem(
                    headlineContent = { Text(saved.name ?: saved.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { if (saved.name != null) Text(saved.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { xyz.jeng.jengtube.ui.components.Avatar(saved.avatarUrl, size = 40, name = saved.name ?: saved.email) },
                    trailingContent = {
                        if (saved.email == current) Icon(Icons.Filled.Check, tr("Current account"))
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onDismiss()
                        account.switchTo(saved.email)
                    },
                )
            }
            ListItem(
                headlineContent = { Text(tr("Add account")) },
                leadingContent = { Icon(Icons.Filled.PersonAdd, null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable {
                    onDismiss()
                    account.addAccount()
                },
            )
            ListItem(
                headlineContent = { Text(if (current != null) tr("Sign out of %s", current) else tr("Sign out")) },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.Logout, null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable {
                    onDismiss()
                    account.signOut()
                },
            )
        }
    }
}

/** A playlist in the sideways row: thumbnail with the video count on top, title, subtitle. */
@Composable
private fun PlaylistCard(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    liked: Boolean = false,
    count: Int = -1,
    onClick: () -> Unit,
) {
    Column(Modifier.width(168.dp).clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(if (liked) Brush.linearGradient(listOf(Color(0xFFE53935), Color(0xFF8E24AA))) else SolidColor(Surface2)),
            contentAlignment = Alignment.Center,
        ) {
            if (liked) {
                Icon(Icons.Filled.ThumbUp, null, tint = Color.White, modifier = Modifier.size(36.dp))
            } else {
                if (thumbnailUrl != null) {
                    AsyncImage(thumbnailUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null, modifier = Modifier.size(36.dp))
                }
                if (count >= 0) {
                    Row(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Text(" $count", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** All your playlists, opened from "Show all". */
@Composable
fun PlaylistsScreen(onBack: () -> Unit, onOpenPlaylist: (id: String, title: String) -> Unit) {
    val container = LocalContext.current.appContainer
    var playlists by remember { mutableStateOf(container.account.api.cachedPlaylists()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { container.account.api.myPlaylists() }
            .onSuccess { playlists = it }
            .onFailure { error = it.message }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("Playlists")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when {
            error != null -> MessageBox(tr("Couldn't load playlists"), error, modifier = modifier)
            playlists == null -> xyz.jeng.jengtube.ui.components.LoadingBox(modifier)
            else -> LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
                item(key = "liked") {
                    PlaylistListRow(tr("Liked videos"), tr("Videos you liked"), null, liked = true) { onOpenPlaylist(LIKED, tr("Liked videos")) }
                }
                items(playlists!!, key = { it.id }) { playlist ->
                    PlaylistListRow(playlist.title, tr("%d videos", playlist.count), playlist.thumbnailUrl) {
                        onOpenPlaylist(playlist.id, playlist.title)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistListRow(title: String, subtitle: String, thumbnailUrl: String?, liked: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(140.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (liked) Brush.linearGradient(listOf(Color(0xFFE53935), Color(0xFF8E24AA))) else SolidColor(Surface2)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                liked -> Icon(Icons.Filled.ThumbUp, null, tint = Color.White, modifier = Modifier.size(28.dp))
                thumbnailUrl != null -> AsyncImage(thumbnailUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else -> Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null)
            }
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The full watch history, opened from "Show all". */
@Composable
fun HistoryScreen(onBack: () -> Unit, onPlay: (WatchHistoryEntry) -> Unit) {
    val container = LocalContext.current.appContainer
    val historyFlow = remember { container.watchHistory.all() }
    val historyOrNull by historyFlow.collectAsStateWithLifecycle(initialValue = null)
    val history = historyOrNull.orEmpty()
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("History")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
                actions = {
                    if (history.isNotEmpty()) {
                        IconButton(onClick = { scope.launch { container.watchHistory.clear() } }) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = tr("Clear history"))
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (historyOrNull == null) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (history.isEmpty()) {
            MessageBox(tr("No watch history"), null, modifier = Modifier.fillMaxSize().padding(padding))
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(history, key = { it.videoId }) { entry ->
                    VideoRow(
                        title = entry.title,
                        channel = entry.channelName,
                        meta = null,
                        thumbnailUrl = entry.thumbnailUrl,
                        durationSeconds = entry.durationSeconds,
                        isLive = false,
                        onClick = { onPlay(entry) },
                        progress = if (entry.durationSeconds > 0) entry.positionMs / (entry.durationSeconds * 1000f) else null,
                        trailing = {
                            IconButton(onClick = { scope.launch { container.watchHistory.delete(entry.videoId) } }) {
                                Icon(Icons.Outlined.Close, contentDescription = tr("Remove"))
                            }
                        },
                    )
                }
            }
        }
    }
}
