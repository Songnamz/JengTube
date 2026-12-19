@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.home

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.collectAsState
import xyz.jeng.jengtube.data.toVideoItem
import xyz.jeng.jengtube.ui.components.ContinueWatchingRow
import xyz.jeng.jengtube.ui.components.FeedGrid
import xyz.jeng.jengtube.ui.components.fullWidthItem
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.AppContainer
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.data.HomeCategory
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.mixOf
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MainTopBar
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.MixCard
import xyz.jeng.jengtube.ui.components.VideoCard

/** Mixes in "For you": the first after a few videos, the others further apart. */
private const val HOME_MIXES = 4
private const val FIRST_MIX_AT = 3
private const val VIDEOS_BETWEEN_MIXES = 8

private fun withMixes(videos: List<VideoItem>, mixes: List<SearchResult.Playlist>): List<SearchResult> = buildList {
    videos.forEachIndexed { i, video ->
        if (i >= FIRST_MIX_AT && (i - FIRST_MIX_AT) % VIDEOS_BETWEEN_MIXES == 0) {
            mixes.getOrNull((i - FIRST_MIX_AT) / VIDEOS_BETWEEN_MIXES)?.let { add(it) }
        }
        add(SearchResult.Video(video))
    }
}

private const val SAVED_FEED_MAX_AGE_MS = 6 * 60 * 60 * 1000L

/** A saved feed this new is used as it is: too many requests make YouTube refuse the phone. */
private const val SAVED_FEED_FRESH_MS = 30 * 60 * 1000L

/** YouTube category ids behind the Home tabs that can be personalized. */
private val CATEGORY_IDS = mapOf(
    "trending_music" to setOf("10"),
    "trending_gaming" to setOf("20"),
    // Film & Animation, Entertainment, Movies, Shows, Trailers.
    "trending_movies_and_shows" to setOf("1", "24", "30", "43", "44"),
)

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

    /** Mixes made from videos you watched, shown among the videos of "For you". */
    var mixes by mutableStateOf<List<SearchResult.Playlist>>(emptyList())
        private set

    /** Goes up whenever a new feed replaces the list, so the screen jumps back to the top. */
    var feedVersion by mutableStateOf(0)
        private set

    private val cache = mutableMapOf<String, Pair<List<VideoItem>, String?>>()

    /** "For you" videos shown in recent feeds, so a refresh brings new ones first. */
    private val recentlyShown = LinkedHashSet<String>()
    private var lastSeeds = emptySet<String>()
    /** Signed in: your liked videos' ids, newest first (loaded once). */
    private var liked: List<String>? = null
    /** Goes up when the account changes: feeds still loading for the previous one are dropped. */
    private var accountVersion = 0
    /** YouTube category of videos you watched or liked ("" when YouTube didn't say). */
    private val categoryOf = HashMap<String, String>()

    init {
        load(selected)
        // Signing in (it finishes after Home first loads), switching account or signing out:
        // other liked videos, so build the feeds again.
        viewModelScope.launch {
            container.account.state
                .filter { it !is AccountState.Working }
                .map { if (it is AccountState.SignedIn) it.email ?: "?" else "" }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    accountVersion++
                    liked = null
                    cache.clear()
                    load(selected)
                }
        }
    }

    fun select(category: HomeCategory) {
        if (category != selected) feedVersion++
        selected = category
        load(category)
    }

    fun refresh() = load(selected, refresh = true)

    /** Other mixes each time. They need no request until one is opened. */
    private suspend fun pickMixes() {
        mixes = container.watchHistory.all().first()
            .filter { it.durationSeconds > 60 && it.title.isNotBlank() }
            .distinctBy { it.videoId }.take(40)
            .distinctBy { it.channelName }
            .shuffled().take(HOME_MIXES).map { mixOf(it.toVideoItem()) }
    }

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
        val version = accountVersion
        if (category.kioskId == YoutubeRepository.FOR_YOU) viewModelScope.launch { pickMixes() }
        viewModelScope.launch {
            val owner = container.watchHistory.owner()
            // Show the feed saved last time right away, then load a fresh one.
            var showingSaved = false
            var savedAge = Long.MAX_VALUE
            if (!refresh) {
                val saved = container.homeCache.read(owner, category.kioskId)
                if (version != accountVersion) return@launch
                if (saved != null && saved.items.isNotEmpty() && selected == category) {
                    items = saved.items
                    note = saved.note
                    loading = false
                    showingSaved = true
                    savedAge = System.currentTimeMillis() - saved.savedAt
                    // Opened again soon after: no new requests (pull down for other videos). A feed with
                    // a note is a stand-in, such as trending, so that one is still replaced.
                    if (savedAge in 0 until SAVED_FEED_FRESH_MS && saved.note == null) {
                        cache[category.kioskId] = saved.items to null
                        fillAvatars(category, saved.items, saveFor = owner, savedAt = saved.savedAt)
                        return@launch
                    }
                    fillAvatars(category, saved.items, saveFor = null)
                } else if (selected == category) {
                    items = emptyList()
                    loading = true
                }
            }
            try {
                val (list, message) = if (category.kioskId == YoutubeRepository.FOR_YOU) forYou() else categoryFeed(category.kioskId)
                if (version != accountVersion) return@launch
                container.homeCache.write(owner, category.kioskId, list, message)
                if (version != accountVersion) return@launch
                // A recent saved feed stays on screen (no jump while you scroll); the fresh one
                // shows on pull-to-refresh or next launch. An old one is replaced right away.
                val replace = !showingSaved || savedAge > SAVED_FEED_MAX_AGE_MS
                cache[category.kioskId] = if (replace) list to message else items to note
                if (selected == category && replace) {
                    items = list
                    note = message
                    if (refresh) feedVersion++
                }
                fillAvatars(category, list, saveFor = owner, savedNote = message)
            } catch (e: Exception) {
                if (version != accountVersion) return@launch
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
                if (selected == category && version == accountVersion) {
                    loading = false
                    refreshing = false
                }
            }
        }
    }

    /** A category tab: your own picks first when signed in, then YouTube's trending list. */
    private suspend fun categoryFeed(kioskId: String): Pair<List<VideoItem>, String?> {
        if (kioskId == YoutubeRepository.THAI_HITS) return repo.thaiHits() to null
        val personal = personalCategory(kioskId)
        val trending = runCatching { repo.kiosk(kioskId).items }
        if (personal == null) return trending.getOrThrow() to null
        val ids = personal.map { it.id }.toHashSet()
        val rest = trending.getOrDefault(emptyList()).filter { it.id !in ids }
        return (personal.take(40) + rest) to null
    }

    private fun rememberShown(shown: List<VideoItem>) {
        shown.forEach { recentlyShown.remove(it.id); recentlyShown.add(it.id) }
        while (recentlyShown.size > 400) recentlyShown.remove(recentlyShown.first())
    }

    /**
     * Mixes come without channel pictures, view counts and upload times: look them up, then show
     * them in place (pictures first, as they're usually quicker). [saveFor]: the account whose saved
     * feed gets them too, null to save nothing.
     */
    private fun fillAvatars(category: HomeCategory, list: List<VideoItem>, saveFor: String?, savedNote: String? = null, savedAt: Long = System.currentTimeMillis()) {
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
            if (saveFor != null) container.homeCache.write(saveFor, category.kioskId, filled, savedNote, savedAt)
        }
    }

    /**
     * Personal feed: YouTube's mixes for a few videos you watched (and, when signed in, liked),
     * interleaved, without videos you just watched. Each refresh picks different seeds.
     */
    private suspend fun forYou(): Pair<List<VideoItem>, String?> {
        val history = container.watchHistory.all().first().distinctBy { it.videoId }.map { it.videoId }
        val liked = likedIds()
        if (history.isEmpty() && liked.isEmpty()) {
            val trending = repo.kiosk("trending_music").items
            return trending to tr("Watch a few videos and this becomes your own feed. Trending music for now.")
        }
        // A couple of the latest watched and liked videos plus a random pick from further back,
        // avoiding the seeds used last time, so each refresh draws from different mixes.
        val pool = (history.take(50) + liked).distinct()
        val fresh = pool.filterNot { it in lastSeeds }.ifEmpty { pool }
        val recentWatched = history.take(6).filter { it in fresh }
        val recentLiked = liked.take(6).filter { it in fresh }
        val seeds = (recentWatched.shuffled().take(2) + recentLiked.shuffled().take(2)).distinct().let { first ->
            first + (fresh - first.toSet()).shuffled().take(8 - first.size)
        }
        lastSeeds = seeds.toSet()
        val feed = try {
            mixFeed(seeds, exclude = history.take(30).toSet(), avoid = recentlyShown)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // YouTube gave none of the mixes (#39). Trending beats an empty page, but doesn't replace
            // a feed saved earlier.
            if (container.homeCache.read(container.watchHistory.owner(), YoutubeRepository.FOR_YOU)?.items?.isNotEmpty() == true) throw e
            val trending = runCatching { repo.kiosk("trending_music").items }.getOrDefault(emptyList())
            if (trending.isEmpty()) throw e
            return trending to tr("YouTube's recommendations aren't available right now. Trending music for now.")
        }
        return feed to null
    }

    /**
     * Music, Gaming and Movies & shows when signed in: mixes for the videos you watched or liked in
     * that YouTube category, followed by the usual trending list. Null when there's nothing to go on.
     */
    private suspend fun personalCategory(kioskId: String): List<VideoItem>? {
        val wanted = CATEGORY_IDS[kioskId] ?: return null
        val account = container.account
        if (!account.isSignedIn) return null
        val history = container.watchHistory.all().first().distinctBy { it.videoId }.map { it.videoId }
        val candidates = (history.take(100) + likedIds()).distinct()
        val unknown = candidates.filter { it !in categoryOf }
        if (unknown.isNotEmpty()) {
            runCatching { account.api.videoCategories(unknown) }.getOrNull()?.let { found ->
                categoryOf.putAll(found)
                unknown.filter { it !in found }.forEach { categoryOf[it] = "" }
            }
        }
        val matching = candidates.filter { id -> categoryOf[id]?.let { it in wanted } == true }
        if (matching.isEmpty()) return null
        val seeds = (matching.take(4) + matching.drop(4).shuffled().take(3)).distinct()
        return runCatching { mixFeed(seeds, exclude = history.take(30).toSet(), avoid = emptySet()) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    /** Your liked videos (newest first), when signed in. Loaded once per session. */
    private suspend fun likedIds(): List<String> {
        val account = container.account
        if (!account.isSignedIn) return emptyList()
        liked?.let { return it }
        val version = accountVersion
        return runCatching { account.api.likedVideos().map { it.id } }.getOrNull()?.also { if (version == accountVersion) liked = it } ?: emptyList()
    }

    /** YouTube's mixes for these videos, interleaved: one from each mix in turn. */
    private suspend fun mixFeed(seeds: List<String>, exclude: Set<String>, avoid: Set<String>): List<VideoItem> {
        var failure: Throwable? = null
        val mixes = coroutineScope {
            seeds.map { seed ->
                async {
                    runCatching { repo.mix(seed).filterNot { it.id == seed } }
                        .onFailure { if (failure == null) failure = it }
                        .getOrDefault(emptyList())
                }
            }.awaitAll()
        }.filter { it.isNotEmpty() }
        // Keep why the mixes failed (e.g. no internet), so the error report says so.
        if (mixes.isEmpty()) throw IllegalStateException(tr("Couldn't load recommendations. Pull down to try again."), failure)

        val seen = HashSet<String>()
        val feed = mutableListOf<VideoItem>()
        val iterators = mixes.shuffled().map { it.iterator() }
        var added = true
        while (added && feed.size < 80) {
            added = false
            for (it in iterators) {
                while (it.hasNext()) {
                    val item = it.next()
                    if (item.id !in exclude && item.id !in avoid && seen.add(item.id)) {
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
                .filter { it.id !in exclude && seen.add(it.id) }
                .shuffled()
                .take(80 - feed.size)
        }
        return feed
    }
}

@Composable
fun HomeScreen(onPlay: (VideoItem) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val container = LocalContext.current.appContainer
    val vm = viewModel { HomeViewModel(container) }
    val gridState = rememberLazyGridState()
    LaunchedEffect(vm.feedVersion) { if (vm.feedVersion > 0) gridState.scrollToItem(0) }
    val hidden by container.feedFilter.hidden.collectAsState()
    val unfinished by container.watchProgress.unfinished.collectAsState()
    val forYou = vm.selected.kioskId == YoutubeRepository.FOR_YOU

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
                FeedGrid(gridState, Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp)) { viewport ->
                    if (forYou && unfinished.isNotEmpty() && !vm.loading) {
                        fullWidthItem("continue") {
                            ContinueWatchingRow(unfinished) { entry -> onPlay(entry.toVideoItem()) }
                        }
                    }
                    val shown = vm.items.filter(hidden::allows)
                    when {
                        vm.loading -> fullWidthItem { Box(Modifier.fillMaxWidth().height(viewport)) { LoadingBox() } }
                        vm.error != null -> fullWidthItem {
                            Box(Modifier.fillMaxWidth().height(viewport)) {
                                MessageBox(tr("Couldn't load videos"), vm.error, actionLabel = tr("Retry"), onAction = vm::refresh)
                            }
                        }
                        shown.isEmpty() -> fullWidthItem {
                            Box(Modifier.fillMaxWidth().height(viewport)) { MessageBox(tr("Nothing here right now"), tr("Pull down to refresh.")) }
                        }
                        else -> {
                            vm.note?.let { message ->
                                fullWidthItem {
                                    Text(
                                        message,
                                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            val feed = if (forYou) withMixes(shown, vm.mixes) else shown.map { SearchResult.Video(it) }
                            items(feed, key = { it.key }) { entry ->
                                if (entry is SearchResult.Playlist) {
                                    MixCard(entry) { container.playback.playMix(entry) }
                                } else if (entry is SearchResult.Video) {
                                    VideoCard(entry.item, hideable = true) { onPlay(entry.item) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
