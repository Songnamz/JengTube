@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.subscriptions

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.launch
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

@Composable
fun SubscriptionsScreen(onPlay: (VideoItem) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val container = LocalContext.current.appContainer
    val account by container.account.state.collectAsStateWithLifecycle()

    Scaffold(topBar = { MainTopBar(onSearch, onSettings) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val signedIn = account as? AccountState.SignedIn
            if (signedIn != null) {
                SubscriptionFeed(container, signedIn.email, onPlay)
            } else {
                SignInPrompt(
                    title = tr("Your subscriptions"),
                    body = tr("Sign in with Google to see the newest videos from channels you subscribe to. Shorts and live streams are left out."),
                )
            }
        }
    }
}

@Composable
private fun SubscriptionFeed(container: AppContainer, email: String?, onPlay: (VideoItem) -> Unit) {
    // One feed per account, so switching accounts shows the right subscriptions.
    val vm = viewModel(key = "subscriptions-$email") { SubscriptionsViewModel(container) }
    LaunchedEffect(Unit) { vm.ensureLoaded() }

    PullToRefreshBox(isRefreshing = vm.refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
        val hidden by container.feedFilter.hidden.collectAsStateWithLifecycle()
        val channels = vm.channels.filterNot { hidden.isBlocked(it.url, it.title) }
        FeedGrid(rememberLazyGridState(), Modifier.fillMaxSize()) { viewport ->
            if (channels.isNotEmpty()) {
                fullWidthItem {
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
                                    .clickable { vm.select(channel.id) }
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
}
