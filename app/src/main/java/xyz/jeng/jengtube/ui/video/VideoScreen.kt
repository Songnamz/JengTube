package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.account.Rating
import xyz.jeng.jengtube.ui.account.AccountErrorDialog
import xyz.jeng.jengtube.ui.account.SaveToPlaylistSheet
import xyz.jeng.jengtube.ui.account.rememberRequireSignIn
import xyz.jeng.jengtube.ui.account.rememberVideoAccountActions
import xyz.jeng.jengtube.ui.account.rememberVideoAccountState
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.ui.theme.JengRed
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.PlaylistRow
import xyz.jeng.jengtube.ui.components.VideoRow
import xyz.jeng.jengtube.ui.theme.Background
import xyz.jeng.jengtube.ui.theme.Surface2

@Composable
fun VideoScreen(
    controller: PlaybackController,
    state: PlaybackUiState,
    onOpenPlaylist: (SearchResult.Playlist) -> Unit = {},
    onOpenChannel: (String) -> Unit = {},
) {
    val activity = LocalActivity.current
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Tablets: turning the screen doesn't mean fullscreen, and wide screens get two columns.
    val tablet = configuration.smallestScreenWidthDp >= 600
    var tabletFullscreen by rememberSaveable { mutableStateOf(false) }
    val fullscreen = if (tablet) tabletFullscreen else landscape

    fun setFullscreen(on: Boolean) {
        if (tablet) {
            tabletFullscreen = on
            return
        }
        activity?.requestedOrientation = if (on) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    val collapse = {
        if (fullscreen) setFullscreen(false)
        controller.setExpanded(false)
    }

    BackHandler { if (fullscreen) setFullscreen(false) else collapse() }

    // Hide system bars in fullscreen, restore orientation when leaving the video screen.
    DisposableEffect(fullscreen, activity) {
        activity?.let { setSystemBarsHidden(it, fullscreen) }
        onDispose { activity?.let { setSystemBarsHidden(it, false) } }
    }
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    if (fullscreen) {
        PlayerBox(
            controller = controller,
            state = state,
            fullscreen = true,
            onToggleFullscreen = { setFullscreen(false) },
            onCollapse = collapse,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }

    if (configuration.screenWidthDp >= 840) {
        // Wide screen: player and details on the left, queue and Up next on the right.
        Row(Modifier.fillMaxSize().background(Background).statusBarsPadding()) {
            Column(Modifier.weight(0.64f).fillMaxHeight()) {
                PlayerBox(
                    controller = controller,
                    state = state,
                    fullscreen = false,
                    onToggleFullscreen = { setFullscreen(true) },
                    onCollapse = collapse,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
                VideoDetailsList(controller, state, onOpenChannel, onOpenPlaylist, showMain = true, showSide = false)
            }
            Column(Modifier.weight(0.36f).fillMaxHeight()) {
                Box(Modifier.weight(1f)) { VideoDetailsList(controller, state, onOpenChannel, onOpenPlaylist, showMain = false, showSide = true) }
                PlaylistBar(controller, state)
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().background(Background).statusBarsPadding()) {
        PlayerBox(
            controller = controller,
            state = state,
            fullscreen = false,
            onToggleFullscreen = { setFullscreen(true) },
            onCollapse = collapse,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        Box(Modifier.weight(1f)) { VideoDetailsList(controller, state, onOpenChannel, onOpenPlaylist) }
        PlaylistBar(controller, state)
    }
}

private fun setSystemBarsHidden(activity: Activity, hidden: Boolean) {
    val window = activity.window
    val insets = WindowCompat.getInsetsController(window, window.decorView)
    if (hidden) {
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        insets.show(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun VideoDetailsList(
    controller: PlaybackController,
    state: PlaybackUiState,
    onOpenChannel: (String) -> Unit,
    onOpenPlaylist: (SearchResult.Playlist) -> Unit,
    // Wide screens show the details ([showMain]) and the queue and Up next ([showSide]) side by side.
    showMain: Boolean = true,
    showSide: Boolean = true,
) {
    val accountState = rememberVideoAccountState(state.videoId, state.details?.channelUrl)
    val accountActions = rememberVideoAccountActions(accountState)
    val requireSignIn = rememberRequireSignIn()
    var saveSheet by remember { mutableStateOf(false) }
    if (saveSheet && state.videoId != null) SaveToPlaylistSheet(state.videoId!!) { saveSheet = false }
    AccountErrorDialog()
    val context = LocalContext.current
    val details = state.details
    var descriptionOpen by remember(state.videoId) { mutableStateOf(false) }
    var downloadSheet by remember { mutableStateOf(false) }
    var commentsSheet by remember(state.videoId) { mutableStateOf(false) }
    if (downloadSheet) DownloadSheet(controller, state) { downloadSheet = false }
    val comments = state.url?.let { rememberCommentsState(it) }
    if (commentsSheet && comments != null) CommentsSheet(comments) { commentsSheet = false }
    val downloadEntryFlow = remember(state.videoId) { state.videoId?.let { context.appContainer.downloads.observe(it) } }
    val downloadEntries = downloadEntryFlow?.collectAsStateWithLifecycle(initialValue = emptyList())?.value.orEmpty()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
      if (showMain) {
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { descriptionOpen = !descriptionOpen }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .animateContentSize()
            ) {
                Text(
                    state.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (descriptionOpen) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (details != null) {
                    val meta = Format.metaLine(Format.views(details.viewCount), Format.uploaded(details.uploadedText))
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            append(meta)
                            if (meta.isNotEmpty()) append("  ")
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White, fontWeight = FontWeight.Bold))
                            append(if (descriptionOpen) tr("Show less") else tr("...more"))
                            pop()
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        if (state.isWeb) {
            item { WebModeNote(onTryNative = controller::tryNative) }
        }

        if (details == null) {
            item {
                if (state.loading) {
                    LoadingBox(Modifier.fillMaxWidth().padding(32.dp))
                } else if (state.channelName.isNotEmpty()) {
                    Text(
                        state.channelName,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            return@LazyColumn
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = details.channelUrl != null) { details.channelUrl?.let(onOpenChannel) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(details.channelAvatarUrl, size = 40, name = details.channelName)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(details.channelName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (details.subscriberCount >= 0) {
                        Text(
                            Format.subscribers(details.subscriberCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val subscribed = accountState.subscriptionId != null
                if (!context.appContainer.account.isMyChannel(details.channelUrl)) androidx.compose.material3.Button(
                    onClick = { accountActions.toggleSubscribe(details.channelUrl) },
                    enabled = !accountState.busy,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = if (subscribed) Surface2 else Color.White,
                        contentColor = if (subscribed) Color.White else Color.Black,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.height(36.dp),
                ) { Text(if (subscribed) tr("Subscribed") else tr("Subscribe"), style = MaterialTheme.typography.labelLarge) }
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val videoId = state.videoId
                val liked = accountState.rating == Rating.LIKE
                val likes = if (details.likeCount >= 0) details.likeCount + (if (liked) 1 else 0) else -1
                Pill(
                    icon = { Icon(if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, tr("Like"), Modifier.size(18.dp)) },
                    text = if (likes >= 0) Format.compactNumber(likes) else tr("Like"),
                    onClick = { if (videoId != null) accountActions.rate(videoId, Rating.LIKE) },
                )
                Pill(
                    icon = { Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, null, Modifier.size(18.dp)) },
                    text = tr("Save"),
                    onClick = { requireSignIn(tr("save to playlists")) { saveSheet = true } },
                )
                Pill(
                    icon = {
                        Icon(
                            if (downloadEntries.any { it.isDone }) Icons.Outlined.DownloadDone else Icons.Outlined.Download,
                            null,
                            Modifier.size(18.dp),
                        )
                    },
                    text = run {
                        val active = downloadEntries.firstOrNull { it.isActive }
                        when {
                            active != null -> "${(active.progress * 100).toInt()}%"
                            downloadEntries.any { it.isDone } -> tr("Downloaded")
                            downloadEntries.isNotEmpty() -> tr("Failed")
                            else -> tr("Download")
                        }
                    },
                    onClick = { downloadSheet = true },
                )
                Box {
                    var shareMenu by remember { mutableStateOf(false) }
                    var shareAtMs by remember { mutableStateOf(0L) }
                    fun share(text: String?) {
                        shareMenu = false
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                        context.startActivity(Intent.createChooser(send, tr("Share video")))
                    }
                    Pill(
                        icon = { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)) },
                        text = tr("Share"),
                        onClick = {
                            // Past the first few seconds of a normal video: offer a link that starts here.
                            val at = controller.activePlayer.currentPosition
                            if (details.isLive || videoId == null || at < 5_000) {
                                share(state.url)
                            } else {
                                shareAtMs = at
                                shareMenu = true
                            }
                        },
                    )
                    androidx.compose.material3.DropdownMenu(expanded = shareMenu, onDismissRequest = { shareMenu = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(tr("Share at %s", Format.millis(shareAtMs))) },
                            onClick = { share("https://youtu.be/$videoId?t=${shareAtMs / 1000}") },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(tr("Share from the start")) },
                            onClick = { share(state.url) },
                        )
                    }
                }
                // On the web player the caption list may still be on its way: the sheet waits for it.
                if (state.captions.isNotEmpty() || (state.isWeb && !details.isLive)) {
                    var transcript by remember { mutableStateOf(false) }
                    Pill(
                        icon = { Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)) },
                        text = tr("Search in video"),
                        onClick = { transcript = true },
                    )
                    if (transcript) TranscriptSheet(controller, state) { transcript = false }
                }
            }
        }

        if (descriptionOpen && details.description.isNotBlank()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .background(Surface2, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Text(details.description, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        tr("Show less"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clickable { descriptionOpen = false }
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }

        if (details.chapters.size > 1) {
            item {
                Text(
                    tr("Chapters"),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp),
                )
            }
            item {
                androidx.compose.foundation.lazy.LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(details.chapters, key = { "ch-" + it.startMs }) { chapter ->
                        Column(
                            Modifier
                                .width(150.dp)
                                .clickable { controller.seekTo(chapter.startMs) },
                        ) {
                            Box {
                                coil3.compose.AsyncImage(
                                    model = chapter.thumbnailUrl ?: details.thumbnailUrl,
                                    contentDescription = null,
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                        .background(Surface2, RoundedCornerShape(8.dp))
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                                Text(
                                    Format.millis(chapter.startMs),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                            Text(
                                chapter.title,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        if (comments != null && !details.isLive) {
            item { CommentsPreview(comments) { commentsSheet = true } }
        }
        val chatUrl = state.url
        if (chatUrl != null && details.isLive) {
            item(key = "live-chat") { LiveChatPanel(chatUrl) }
        }
      }
        if (details == null || !showSide) {
            item { Spacer(Modifier.navigationBarsPadding()) }
            return@LazyColumn
        }

        if (state.queue.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.QueueMusic, null, Modifier.size(20.dp), tint = JengRed)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        tr("Queue") + " · " + state.queue.size,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = controller::clearQueue) { Text(tr("Clear")) }
                }
            }
            items(state.queue, key = { "q-" + it.id }) { item ->
                val index = state.queue.indexOf(item)
                VideoRow(
                    title = item.title,
                    channel = item.channelName,
                    meta = Format.views(item.viewCount),
                    thumbnailUrl = item.thumbnailUrl,
                    durationSeconds = item.durationSeconds,
                    isLive = item.isLive,
                    onClick = { controller.play(item.url, item, keepPlaylist = true) },
                    trailing = {
                        Column {
                            IconButton(
                                onClick = { controller.moveInQueue(item, -1) },
                                enabled = index > 0,
                                modifier = Modifier.size(32.dp),
                            ) { Icon(Icons.Filled.KeyboardArrowUp, tr("Move up")) }
                            IconButton(
                                onClick = { controller.moveInQueue(item, 1) },
                                enabled = index < state.queue.lastIndex,
                                modifier = Modifier.size(32.dp),
                            ) { Icon(Icons.Filled.KeyboardArrowDown, tr("Move down")) }
                        }
                        IconButton(onClick = { controller.removeFromQueue(item) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.Close, tr("Remove"), Modifier.size(18.dp))
                        }
                    },
                )
            }
        }

        if (details.related.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("Up next"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        tr("Autoplay"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = state.autoplay, onCheckedChange = controller::setAutoplay)
                }
            }
            val queued = state.queue.map { it.id }.toSet()
            // The next video of a playlist is in the bar below; here are the ones outside it.
            val upNext = state.upNext?.takeIf { it.id !in queued && it.id != state.playlist?.next?.id }
            val ordered = listOfNotNull(upNext) + details.related.filter { it.id != upNext?.id && it.id !in queued }
            // Mixes and playlists sit under the first video, like on YouTube.
            items(ordered.take(1), key = { "rel-" + it.id }) { item ->
                VideoRow(item, hideable = true) { controller.play(item.url, item) }
            }
            items(details.relatedPlaylists, key = { "rel-" + it.key }) { playlist ->
                PlaylistRow(playlist) { onOpenPlaylist(playlist) }
            }
            items(ordered.drop(1), key = { "rel-" + it.id }) { item ->
                VideoRow(item, hideable = true) { controller.play(item.url, item) }
            }
        }
        item { Spacer(Modifier.navigationBarsPadding()) }
    }
}

@Composable
private fun Pill(icon: @Composable () -> Unit, text: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .background(Surface2, RoundedCornerShape(50))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        if (text.isNotEmpty()) Text(text, fontSize = 14.sp)
    }
}


/** One quiet line: the video is playing in YouTube's own player, with a way back. */
@Composable
private fun WebModeNote(onTryNative: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Language,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            tr("Playing in web player"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        androidx.compose.material3.TextButton(onClick = onTryNative) {
            Text(tr("Try native"), style = MaterialTheme.typography.labelSmall)
        }
    }
}
