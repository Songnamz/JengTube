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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.ChannelPost
import xyz.jeng.jengtube.data.ChannelShelf
import xyz.jeng.jengtube.data.ChannelTab
import xyz.jeng.jengtube.data.ChannelTabKind
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.ui.account.AccountErrorDialog
import xyz.jeng.jengtube.ui.account.VideoAccountState
import xyz.jeng.jengtube.ui.account.rememberVideoAccountActions
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.theme.Surface2

/** One tab as far as it's loaded. */
data class ChannelTabContent(
    val videos: List<VideoItem> = emptyList(),
    val playlists: List<SearchResult.Playlist> = emptyList(),
    val shelves: List<ChannelShelf> = emptyList(),
    val posts: List<ChannelPost> = emptyList(),
    val next: org.schabi.newpipe.extractor.Page? = null,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
) {
    val isEmpty get() = videos.isEmpty() && playlists.isEmpty() && shelves.isEmpty() && posts.isEmpty()
}

/** Keeps the channel's data while it's in the back stack, so going back is instant. */
class ChannelViewModel(private val container: xyz.jeng.jengtube.AppContainer, url: String) : androidx.lifecycle.ViewModel() {
    var page by mutableStateOf<YoutubeRepository.ChannelPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var tabs by mutableStateOf<List<ChannelTab>>(emptyList())
        private set
    var selected by mutableStateOf<ChannelTabKind?>(null)
        private set

    /** The tabs opened so far: going back to one shows it at once. */
    private val contents = androidx.compose.runtime.mutableStateMapOf<ChannelTabKind, ChannelTabContent>()
    val content: ChannelTabContent? get() = selected?.let { contents[it] }

    init {
        viewModelScope.launch {
            try {
                val channel = container.youtube.channel(url)
                page = channel
                tabs = channel.tabs
                channel.tabs.firstOrNull()?.let { select(it.kind) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
        }
    }

    fun select(kind: ChannelTabKind) {
        selected = kind
        val known = contents[kind]
        if (known == null || known.error != null) load(kind)
    }

    fun retry() {
        selected?.let(::load)
    }

    private fun load(kind: ChannelTabKind) {
        val channel = page ?: return
        val tab = tabs.firstOrNull { it.kind == kind } ?: return
        contents[kind] = ChannelTabContent()
        viewModelScope.launch {
            try {
                val first = container.youtube.channelTab(channel, tab)
                contents[kind] = ChannelTabContent(
                    first.videos, first.playlists, first.shelves, first.posts, first.nextPage, loading = false,
                )
                // Nothing on the channel's Home page: start with its videos instead.
                if (kind == ChannelTabKind.HOME && first.isEmpty && tabs.size > 1) {
                    tabs = tabs.filter { it.kind != kind }
                    if (selected == kind) select(tabs.first().kind)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                contents[kind] = ChannelTabContent(loading = false, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun loadMore() {
        val channel = page ?: return
        val kind = selected ?: return
        val tab = tabs.firstOrNull { it.kind == kind } ?: return
        val now = contents[kind] ?: return
        val next = now.next ?: return
        if (now.loading || now.loadingMore) return
        contents[kind] = now.copy(loadingMore = true)
        viewModelScope.launch {
            contents[kind] = try {
                val more = container.youtube.channelTab(channel, tab, next)
                now.copy(
                    videos = (now.videos + more.videos).distinctBy { it.id },
                    playlists = (now.playlists + more.playlists).distinctBy { it.id },
                    posts = (now.posts + more.posts).distinctBy { it.id },
                    next = more.nextPage,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                now.copy(next = null)
            }
        }
    }
}

@Composable
fun ChannelScreen(
    url: String,
    onBack: () -> Unit,
    onPlay: (VideoItem) -> Unit,
    onOpenPlaylist: (SearchResult.Playlist) -> Unit,
) {
    val container = LocalContext.current.appContainer
    val vm = androidx.lifecycle.viewmodel.compose.viewModel(key = "channel-$url") { ChannelViewModel(container, url) }
    val page = vm.page
    val error = vm.error
    val content = vm.content
    val scope = rememberCoroutineScope()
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
    LaunchedEffect(nearEnd, vm.selected, content?.next) { if (nearEnd) vm.loadMore() }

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
                item(key = "header") {
                  Column {
                    if (channel.bannerUrl != null) {
                        AsyncImage(
                            channel.bannerUrl, null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 4f).background(Surface2),
                        )
                    }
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
                    if (channel.description.isNotBlank()) {
                        Text(
                            channel.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (aboutOpen) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { aboutOpen = !aboutOpen }
                                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        )
                    }
                    if (!container.account.isMyChannel(channel.id)) {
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
                        var groupSheet by remember { mutableStateOf(false) }
                        val groups by container.channelGroups.groups.collectAsState()
                        val inGroups = groups.filter { it.contains(channel.id) }.map { it.name }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { groupSheet = true },
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp).height(40.dp),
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
                stickyHeader(key = "tabs") {
                    ChannelTabRow(vm.tabs.map { it.kind }, vm.selected) { kind ->
                        vm.select(kind)
                        // Scrolled down: start the other tab from its top, with the tabs still in view.
                        if (listState.firstVisibleItemIndex >= 1) scope.launch { listState.scrollToItem(1) }
                    }
                }
                val kind = vm.selected
                when {
                    kind == null -> item { MessageBox(tr("Nothing here yet"), null, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
                    content == null || content.loading -> item { LoadingBox(Modifier.fillMaxWidth().padding(48.dp)) }
                    content.error != null -> item {
                        MessageBox(
                            tr("Couldn't load this tab"), content.error, tr("Retry"), vm::retry,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                    content.isEmpty && content.next == null -> item {
                        MessageBox(tr("Nothing here yet"), null, modifier = Modifier.fillMaxWidth().padding(32.dp))
                    }
                    else -> channelTabItems(kind, content, hidden::visible, onPlay, onOpenPlaylist)
                }
                if (content?.loadingMore == true) {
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
