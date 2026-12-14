@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package xyz.jeng.jengtube.ui.subscriptions

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import xyz.jeng.jengtube.ui.components.FeedGrid
import xyz.jeng.jengtube.ui.components.fullWidthItem
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import xyz.jeng.jengtube.data.ChannelGroup
import xyz.jeng.jengtube.data.GroupChannel
import xyz.jeng.jengtube.AppContainer
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.account.Channel
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.ui.account.SignInPrompt
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MainTopBar
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoCard

class SubscriptionsViewModel(private val container: AppContainer) : ViewModel() {
    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var feed by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Show only this channel's videos (tap its avatar); null = all. */
    var selected by mutableStateOf<String?>(null)
        private set
    private var loaded = false

    fun ensureLoaded() {
        if (!loaded) load(refresh = false)
    }

    fun refresh() = load(refresh = true)

    fun select(channelId: String?) {
        selected = if (selected == channelId) null else channelId
    }

    private fun load(refresh: Boolean) {
        if (loading || refreshing) return
        if (refresh) refreshing = true else loading = true
        error = null
        viewModelScope.launch {
            try {
                val api = container.account.api
                val subs = api.subscriptions()
                channels = subs
                feed = api.feed(subs)
                loaded = true
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
                refreshing = false
            }
        }
    }
}

/** Feeds of your channel groups, fetched without a Google account (newest videos first). */
class GroupFeedViewModel(private val container: AppContainer) : ViewModel() {
    data class Feed(val key: String, val items: List<VideoItem>, val loading: Boolean, val error: String?)

    var feeds by mutableStateOf<Map<String, Feed>>(emptyMap())
        private set

    fun load(group: ChannelGroup, refresh: Boolean = false) {
        val key = group.channels.joinToString(",") { it.id }
        val current = feeds[group.id]
        if (current != null && current.key == key && (current.loading || !refresh)) return
        feeds = feeds + (group.id to Feed(key, current?.items.orEmpty(), loading = true, error = null))
        viewModelScope.launch {
            val limit = Semaphore(6)
            val results = group.channels.map { c ->
                async { limit.withPermit { runCatching { container.youtube.channelLatest(c.url).take(15) } } }
            }.awaitAll()
            val items = results.flatMap { it.getOrDefault(emptyList()) }
                .sortedByDescending { it.second ?: 0L }
                .map { it.first }
                .distinctBy { it.id }
            val error = if (items.isEmpty()) results.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { it.message ?: it.javaClass.simpleName } else null
            feeds = feeds + (group.id to Feed(key, items, loading = false, error = error))
        }
    }
}

@Composable
fun SubscriptionsScreen(onPlay: (VideoItem) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val container = LocalContext.current.appContainer
    val account by container.account.state.collectAsStateWithLifecycle()
    val groups by container.channelGroups.groups.collectAsStateWithLifecycle()
    val groupVm = viewModel(key = "channel-groups") { GroupFeedViewModel(container) }

    Scaffold(topBar = { MainTopBar(onSearch, onSettings) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val signedIn = account as? AccountState.SignedIn
            when {
                signedIn != null -> SubscriptionFeed(container, signedIn.email, groups, groupVm, onPlay)
                groups.isNotEmpty() -> GroupsOnlyFeed(container, groups, groupVm, onPlay)
                else -> SignInPrompt(
                    title = tr("Your subscriptions"),
                    body = tr("Sign in with Google to see the newest videos from channels you subscribe to. Or, without signing in, open any channel and tap Add to group: each group gets its own feed here."),
                )
            }
        }
    }
}

/** Not signed in: just your groups (the first one is shown to start with). */
@Composable
private fun GroupsOnlyFeed(container: AppContainer, groups: List<ChannelGroup>, groupVm: GroupFeedViewModel, onPlay: (VideoItem) -> Unit) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val group = groups.firstOrNull { it.id == selectedId } ?: groups.first()
    LaunchedEffect(group) { groupVm.load(group) }
    val feed = groupVm.feeds[group.id]
    val refreshing = feed != null && feed.loading && feed.items.isNotEmpty()
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { groupVm.load(group, refresh = true) }, modifier = Modifier.fillMaxSize()) {
        val hidden by container.feedFilter.hidden.collectAsStateWithLifecycle()
        FeedGrid(rememberLazyGridState(), Modifier.fillMaxSize()) { viewport ->
            fullWidthItem(key = "groups") { GroupChips(groups, group.id, showAll = false) { selectedId = it } }
            groupFeedItems(feed, group, hidden, viewport, onPlay)
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.groupFeedItems(
    feed: GroupFeedViewModel.Feed?,
    group: ChannelGroup,
    hidden: xyz.jeng.jengtube.data.FeedFilter.Hidden,
    viewport: androidx.compose.ui.unit.Dp,
    onPlay: (VideoItem) -> Unit,
) {
    val shown = feed?.items.orEmpty().filter(hidden::visible)
    when {
        group.channels.isEmpty() -> fullWidthItem(key = "group-empty") {
            Box(Modifier.fillMaxWidth().height(viewport * 0.7f)) {
                MessageBox(tr("No channels in this group yet"), tr("Open a channel and tap Add to group."))
            }
        }
        feed == null || feed.items.isEmpty() && feed.loading -> fullWidthItem(key = "group-loading") {
            Box(Modifier.fillMaxWidth().height(viewport * 0.7f)) { LoadingBox() }
        }
        feed.error != null -> fullWidthItem(key = "group-error") {
            Box(Modifier.fillMaxWidth().height(viewport * 0.7f)) { MessageBox(tr("Couldn't load this group"), feed.error) }
        }
        shown.isEmpty() -> fullWidthItem(key = "group-none") {
            Box(Modifier.fillMaxWidth().height(viewport * 0.7f)) { MessageBox(tr("No videos yet"), tr("Pull down to refresh.")) }
        }
        else -> gridItems(shown, key = { "g-" + it.id }) { item -> VideoCard(item) { onPlay(item) } }
    }
}

@Composable
private fun SubscriptionFeed(
    container: AppContainer,
    email: String?,
    groups: List<ChannelGroup>,
    groupVm: GroupFeedViewModel,
    onPlay: (VideoItem) -> Unit,
) {
    // One feed per account, so switching accounts shows the right subscriptions.
    val vm = viewModel(key = "subscriptions-$email") { SubscriptionsViewModel(container) }
    LaunchedEffect(Unit) { vm.ensureLoaded() }
    var selectedGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val group = groups.firstOrNull { it.id == selectedGroupId }
    LaunchedEffect(group) { group?.let { groupVm.load(it) } }
    var groupSheetFor by remember { mutableStateOf<Channel?>(null) }

    val refreshing = if (group == null) vm.refreshing else groupVm.feeds[group.id]?.let { it.loading && it.items.isNotEmpty() } == true
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { if (group == null) vm.refresh() else groupVm.load(group, refresh = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
        val hidden by container.feedFilter.hidden.collectAsStateWithLifecycle()
        val channels = vm.channels.filterNot { hidden.isBlocked(it.url, it.title) }
        FeedGrid(rememberLazyGridState(), Modifier.fillMaxSize()) { viewport ->
            fullWidthItem(key = "groups") { GroupChips(groups, group?.id, showAll = true) { selectedGroupId = it } }
            if (group != null) {
                groupFeedItems(groupVm.feeds[group.id], group, hidden, viewport, onPlay)
                return@FeedGrid
            }
            if (channels.isNotEmpty()) {
                fullWidthItem(key = "channels") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(channels, key = { it.id }) { channel ->
                            val selected = vm.selected == channel.id
                            Column(
                                Modifier
                                    .width(64.dp)
                                    .background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(12.dp))
                                    // Long press: put the channel in a group.
                                    .combinedClickable(onClick = { vm.select(channel.id) }, onLongClick = { groupSheetFor = channel })
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Avatar(channel.avatarUrl, size = 52, name = channel.title)
                                Text(
                                    channel.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
            val shown = (vm.selected?.let { id -> vm.feed.filter { it.channelUrl?.endsWith(id) == true } } ?: vm.feed).filter(hidden::visible)
            when {
                vm.loading -> fullWidthItem { Box(Modifier.fillMaxWidth().height(viewport)) { LoadingBox() } }
                vm.error != null -> fullWidthItem {
                    Box(Modifier.fillMaxWidth().height(viewport)) {
                        MessageBox(tr("Couldn't load subscriptions"), vm.error, actionLabel = tr("Retry"), onAction = vm::refresh)
                    }
                }
                shown.isEmpty() -> fullWidthItem {
                    Box(Modifier.fillMaxWidth().height(viewport)) { MessageBox(tr("No videos yet"), tr("Pull down to refresh.")) }
                }
                else -> gridItems(shown, key = { it.id }) { item -> VideoCard(item) { onPlay(item) } }
            }
        }
    }

    groupSheetFor?.let { c ->
        AddToGroupSheet(GroupChannel(c.id, c.title, c.avatarUrl)) { groupSheetFor = null }
    }
}
