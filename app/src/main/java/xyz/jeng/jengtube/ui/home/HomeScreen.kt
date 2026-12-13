@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.home

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.AppContainer
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.HomeCategory
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MainTopBar
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoCard

private const val SAVED_FEED_MAX_AGE_MS = 6 * 60 * 60 * 1000L

class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.youtube
    val categories = repo.homeCategories

    var selected by mutableStateOf(categories.first())
        private set
    var items by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Shown above the feed, e.g. why "For you" shows trending instead. */
    var note by mutableStateOf<String?>(null)
        private set

    /** Goes up whenever a new feed replaces the list, so the screen jumps back to the top. */
    var feedVersion by mutableStateOf(0)
        private set

    private val cache = mutableMapOf<String, Pair<List<VideoItem>, String?>>()

    /** "For you" videos shown in recent feeds, so a refresh brings new ones first. */
    private val recentlyShown = LinkedHashSet<String>()
    private var lastSeeds = emptySet<String>()

    init {
        load(selected)
    }

    fun select(category: HomeCategory) {
        if (category != selected) feedVersion++
        selected = category
        load(category)
    }

    fun refresh() = load(selected, refresh = true)

    private fun load(category: HomeCategory, refresh: Boolean = false) {
        val cached = cache[category.kioskId]
        if (cached != null && !refresh) {
            items = cached.first
            note = cached.second
            error = null
            loading = false
            return
        }
        if (refresh) refreshing = true
        error = null
        if (category.kioskId == YoutubeRepository.FOR_YOU && selected == category) rememberShown(items)
        viewModelScope.launch {
            // Show the feed saved last time right away, then load a fresh one.
            var showingSaved = false
            var savedAge = Long.MAX_VALUE
            if (!refresh) {
                val saved = container.homeCache.read(category.kioskId)
                if (saved != null && saved.items.isNotEmpty() && selected == category) {
                    items = saved.items
                    note = saved.note
                    loading = false
                    fillAvatars(category, saved.items, persist = false)
                    showingSaved = true
                    savedAge = System.currentTimeMillis() - saved.savedAt
                } else if (selected == category) {
                    items = emptyList()
                    loading = true
                }
            }
            try {
                val (list, message) = if (category.kioskId == YoutubeRepository.FOR_YOU) forYou() else repo.kiosk(category.kioskId).items to null
                container.homeCache.write(category.kioskId, list, message)
                // A recent saved feed stays on screen (no jump while you scroll); the fresh one
                // shows on pull-to-refresh or next launch. An old one is replaced right away.
                val replace = !showingSaved || savedAge > SAVED_FEED_MAX_AGE_MS
                cache[category.kioskId] = if (replace) list to message else items to note
                if (selected == category && replace) {
                    items = list
                    note = message
                    if (refresh) feedVersion++
                }
                fillAvatars(category, list, persist = true, savedNote = message)
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                if (selected == category && !showingSaved) error = message
                container.errorLog.insert(
                    ErrorLogEntry(
                        time = System.currentTimeMillis(),
                        videoUrl = null,
                        stage = "home:${category.kioskId}",
                        message = message,
                        stackTrace = e.stackTraceToString(),
                    )
                )
            } finally {
                if (selected == category) {
                    loading = false
                    refreshing = false
                }
            }
        }
    }

    private fun rememberShown(shown: List<VideoItem>) {
        shown.forEach { recentlyShown.remove(it.id); recentlyShown.add(it.id) }
        while (recentlyShown.size > 400) recentlyShown.remove(recentlyShown.first())
    }

    /**
     * Mixes come without channel pictures, view counts and upload times: look them up, then show
     * them in place (pictures first, as they're usually quicker).
     */
    private fun fillAvatars(category: HomeCategory, list: List<VideoItem>, persist: Boolean, savedNote: String? = null) {
        val needsAvatars = list.any { it.channelAvatarUrl == null }
        val needsStats = list.any { !it.isLive && (it.viewCount < 0 || it.uploadedText.isNullOrBlank()) }
        if (!needsAvatars && !needsStats) return
        viewModelScope.launch {
            var current = list
            suspend fun step(fill: suspend (List<VideoItem>) -> List<VideoItem>) {
                val filled = runCatching { fill(current) }.getOrNull() ?: return
                if (selected == category && items === current) items = filled
                val cached = cache[category.kioskId]
                if (cached != null && cached.first === current) cache[category.kioskId] = filled to cached.second
                current = filled
            }
            if (needsAvatars) step { container.avatars.fill(it) }
            if (needsStats) step { container.videoStats.fill(it) }
            if (current === list) return@launch
            val filled = current
            // Only the freshly fetched feed is saved (the old saved one must not overwrite it).
            if (persist) container.homeCache.write(category.kioskId, filled, savedNote)
        }
    }

    /**
     * Personal feed without signing in: YouTube's mixes for a few recently watched videos,
     * interleaved, without videos you just watched. Each refresh picks different seeds.
     */
    private suspend fun forYou(): Pair<List<VideoItem>, String?> {
        val history = container.watchHistory.all().first()
        if (history.isEmpty()) {
            val trending = repo.kiosk("trending_music").items
            return trending to tr("Watch a few videos and this becomes your own feed. Trending music for now.")
        }
        // A couple of the latest videos plus a random pick from further back, avoiding the
        // seeds used last time, so each refresh draws from different mixes.
        val pool = history.distinctBy { it.videoId }.take(50)
        val fresh = pool.filterNot { it.videoId in lastSeeds }.ifEmpty { pool }
        val seeds = (fresh.take(6).shuffled().take(2) + fresh.drop(6).shuffled().take(6)).distinctBy { it.videoId }
        lastSeeds = seeds.map { it.videoId }.toSet()
        var failure: Throwable? = null
        val mixes = coroutineScope {
            seeds.map { seed ->
                async {
                    runCatching { repo.mix(seed.videoId).filterNot { it.id == seed.videoId } }
                        .onFailure { if (failure == null) failure = it }
                        .getOrDefault(emptyList())
                }
            }.awaitAll()
        }.filter { it.isNotEmpty() }
        // Keep why the mixes failed (e.g. no internet), so the error report says so.
        if (mixes.isEmpty()) throw IllegalStateException(tr("Couldn't load recommendations. Pull down to try again."), failure)

        val recentlyWatched = history.take(30).map { it.videoId }.toSet()
        val seen = HashSet<String>()
        val feed = mutableListOf<VideoItem>()
        val iterators = mixes.shuffled().map { it.iterator() }
        var added = true
        while (added && feed.size < 80) {
            added = false
            for (it in iterators) {
                while (it.hasNext()) {
                    val item = it.next()
                    if (item.id !in recentlyWatched && item.id !in recentlyShown && seen.add(item.id)) {
                        feed += item
                        added = true
                        break
                    }
                }
            }
        }
        // Not enough new videos: fill up with ones shown before (shuffled) rather than show little.
        if (feed.size < 40) {
            feed += mixes.flatten()
                .filter { it.id !in recentlyWatched && seen.add(it.id) }
                .shuffled()
                .take(80 - feed.size)
        }
        return feed to null
    }
}

@Composable
fun HomeScreen(onPlay: (VideoItem) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val container = LocalContext.current.appContainer
    val vm = viewModel { HomeViewModel(container) }
    val listState = rememberLazyListState()
    LaunchedEffect(vm.feedVersion) { if (vm.feedVersion > 0) listState.scrollToItem(0) }

    Scaffold(topBar = { MainTopBar(onSearch, onSettings) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(vm.categories) { category ->
                    FilterChip(
                        selected = category == vm.selected,
                        onClick = { vm.select(category) },
                        label = { Text(category.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color.White,
                            selectedLabelColor = Color.Black,
                        ),
                    )
                }
            }
            PullToRefreshBox(isRefreshing = vm.refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
                // Always a scrollable list, so pull-to-refresh works even on the empty/error screens.
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 8.dp)) {
                    when {
                        vm.loading -> item { Box(Modifier.fillParentMaxSize()) { LoadingBox() } }
                        vm.error != null -> item {
                            Box(Modifier.fillParentMaxSize()) {
                                MessageBox(tr("Couldn't load videos"), vm.error, actionLabel = tr("Retry"), onAction = vm::refresh)
                            }
                        }
                        vm.items.isEmpty() -> item {
                            Box(Modifier.fillParentMaxSize()) { MessageBox(tr("Nothing here right now"), tr("Pull down to refresh.")) }
                        }
                        else -> {
                            vm.note?.let { message ->
                                item {
                                    Text(
                                        message,
                                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            items(vm.items, key = { it.id }) { item -> VideoCard(item) { onPlay(item) } }
                        }
                    }
                }
            }
        }
    }
}
