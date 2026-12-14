@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.channel

import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.filled.MoreVert
import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.ui.account.AccountErrorDialog
import xyz.jeng.jengtube.ui.account.VideoAccountState
import xyz.jeng.jengtube.ui.account.rememberVideoAccountActions
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoRow
import xyz.jeng.jengtube.ui.theme.Surface2

/** Keeps the channel's data while it's in the back stack, so going back is instant. */
class ChannelViewModel(private val container: xyz.jeng.jengtube.AppContainer, url: String) : androidx.lifecycle.ViewModel() {
    var page by mutableStateOf<YoutubeRepository.ChannelPage?>(null)
        private set
    var videos by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    private var next: org.schabi.newpipe.extractor.Page? = null

    init {
        viewModelScope.launch {
            runCatching { container.youtube.channel(url) }
                .onSuccess {
                    page = it
                    videos = it.videos
                    next = it.nextPage
                }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }

    fun loadMore() {
        val current = page ?: return
        val nextPage = next ?: return
        if (loadingMore) return
        loadingMore = true
        viewModelScope.launch {
            runCatching { container.youtube.channelMore(current, nextPage) }.onSuccess { more ->
                val known = videos.map { it.id }.toSet()
                videos = videos + more.items.filter { it.id !in known }
                next = more.nextPage
            }.onFailure { next = null }
            loadingMore = false
        }
    }
}

@Composable
fun ChannelScreen(url: String, onBack: () -> Unit, onPlay: (VideoItem) -> Unit) {
    val container = LocalContext.current.appContainer
    val vm = androidx.lifecycle.viewmodel.compose.viewModel(key = "channel-$url") { ChannelViewModel(container, url) }
    val page = vm.page
    val videos = vm.videos
    val error = vm.error
    val loadingMore = vm.loadingMore
    var aboutOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    // Subscribe button (signed in with Google).
    val account by container.account.state.collectAsStateWithLifecycle()
    val subState = remember(url) { VideoAccountState() }
    val actions = rememberVideoAccountActions(subState)

    LaunchedEffect(page?.id, account is AccountState.SignedIn) {
        val id = page?.id ?: return@LaunchedEffect
        if (account is AccountState.SignedIn) {
            runCatching { subState.subscriptionId = container.account.api.subscriptionId(id) }
        }
    }

    val hidden by container.feedFilter.hidden.collectAsStateWithLifecycle()
    val blocked = page != null && hidden.isBlocked(page.url, page.name)

    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, videos.size) { if (nearEnd) vm.loadMore() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
                actions = {
                    val p = page
                    if (p != null && !container.account.isMyChannel(p.id)) {
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, tr("More")) }
                            androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (blocked) tr("Unblock channel") else tr("Block channel")) },
                                    leadingIcon = { Icon(Icons.Outlined.Block, null) },
                                    onClick = {
                                        menu = false
                                        if (blocked) container.feedFilter.unblock(p.url, p.name)
                                        else container.feedFilter.block(p.url, p.name, p.avatarUrl)
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        val channel = page
        when {
            error != null -> MessageBox(tr("Couldn't open this channel"), error, modifier = modifier)
            channel == null -> LoadingBox(modifier)
            else -> LazyColumn(modifier, state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                if (channel.bannerUrl != null) {
                    item {
                        AsyncImage(
                            channel.bannerUrl, null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 4f).background(Surface2),
                        )
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(channel.avatarUrl, size = 72, name = channel.name)
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(channel.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (channel.subscriberCount >= 0) {
                                Text(
                                    Format.subscribers(channel.subscriberCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (!container.account.isMyChannel(channel.id)) item {
                    val subscribed = subState.subscriptionId != null
                    Button(
                        onClick = { actions.toggleSubscribe("https://www.youtube.com/channel/${channel.id}") },
                        enabled = !subState.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (subscribed) Surface2 else Color.White,
                            contentColor = if (subscribed) Color.White else Color.Black,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(40.dp),
                    ) { Text(if (subscribed) tr("Subscribed") else tr("Subscribe")) }
                }
                if (!container.account.isMyChannel(channel.id)) item {
                    var groupSheet by remember { mutableStateOf(false) }
                    val groups by container.channelGroups.groups.collectAsState()
                    val inGroups = groups.filter { it.contains(channel.id) }.map { it.name }
                    androidx.compose.material3.OutlinedButton(
                        onClick = { groupSheet = true },
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).height(40.dp),
                    ) {
                        Text(
                            if (inGroups.isEmpty()) tr("Add to group") else tr("In groups: %s", inGroups.joinToString(", ")),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (groupSheet) {
                        xyz.jeng.jengtube.ui.subscriptions.AddToGroupSheet(
                            xyz.jeng.jengtube.data.GroupChannel(channel.id, channel.name, channel.avatarUrl),
                        ) { groupSheet = false }
                    }
                }
                if (channel.description.isNotBlank()) {
                    item {
                        Text(
                            channel.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (aboutOpen) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { aboutOpen = !aboutOpen }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
                if (blocked) {
                    item {
                        MessageBox(
                            tr("You blocked this channel"),
                            tr("Its videos are hidden everywhere in JengTube."),
                            actionLabel = tr("Unblock"),
                            onAction = { container.feedFilter.unblock(channel.url, channel.name) },
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                        )
                    }
                    return@LazyColumn
                }
                item {
                    Text(tr("Videos"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp))
                }
                if (videos.isEmpty()) {
                    item { MessageBox(tr("No videos"), null, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
                }
                items(videos, key = { it.id }) { item -> VideoRow(item) { onPlay(item) } }
                if (loadingMore) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.height(28.dp))
                        }
                    }
                }
            }
        }
    }
    AccountErrorDialog()
}
