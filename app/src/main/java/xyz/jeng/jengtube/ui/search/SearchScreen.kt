@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.search

import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import xyz.jeng.jengtube.ui.components.FeedGrid
import xyz.jeng.jengtube.ui.components.PlaylistRow
import xyz.jeng.jengtube.ui.components.fullWidthItem
import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page
import xyz.jeng.jengtube.AppContainer
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.SearchFilters
import xyz.jeng.jengtube.data.SearchResult
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.filled.MoreVert
import xyz.jeng.jengtube.data.db.SearchHistoryEntry
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoCard
import xyz.jeng.jengtube.ui.theme.Surface2

class SearchViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.youtube

    var query by mutableStateOf("")
        private set
    var submitted by mutableStateOf<String?>(null)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    var results by mutableStateOf<List<SearchResult>>(emptyList())
        private set
    var filters by mutableStateOf(SearchFilters())
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var corrected by mutableStateOf<String?>(null)
        private set

    private var nextPage: Page? = null
    private var suggestJob: Job? = null
    private var searchJob: Job? = null

    val history = container.searchHistory.recent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onQueryChange(value: String) {
        query = value
        submitted = null
        suggestJob?.cancel()
        if (value.isBlank()) {
            suggestions = emptyList()
            return
        }
        suggestJob = viewModelScope.launch {
            delay(250)
            suggestions = try {
                repo.suggestions(value)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun submit(value: String = query) {
        val q = value.trim()
        if (q.isEmpty()) return
        query = q
        submitted = q
        suggestJob?.cancel()
        searchJob?.cancel()
        loading = true
        error = null
        results = emptyList()
        nextPage = null
        corrected = null
        searchJob = viewModelScope.launch {
            container.searchHistory.add(SearchHistoryEntry(q, System.currentTimeMillis()))
            try {
                val page = repo.search(q, filters)
                results = page.results
                nextPage = page.nextPage
                corrected = page.correctedQuery
                // Shorts filtering can empty the first page; fetch more right away.
                if (results.size < 6) loadMoreNow()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    fun loadMore() {
        if (loadingMore || nextPage == null) return
        viewModelScope.launch { loadMoreNow() }
    }

    private suspend fun loadMoreNow() {
        val q = submitted ?: return
        val page = nextPage ?: return
        if (loadingMore) return
        loadingMore = true
        try {
            val more = repo.searchMore(q, filters, page)
            val known = results.map { it.key }.toSet()
            results = results + more.results.filterNot { it.key in known }
            nextPage = more.nextPage
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            nextPage = null
        } finally {
            loadingMore = false
        }
    }

    /** New filters: search again right away if there is a search on screen. */
    fun applyFilters(value: SearchFilters) {
        if (value == filters) return
        filters = value
        if (submitted != null) submit(submitted!!)
    }

    fun deleteHistory(q: String) = viewModelScope.launch { container.searchHistory.delete(q) }
}

@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onPlay: (VideoItem) -> Unit,
    onOpenChannel: (String) -> Unit = {},
    onOpenPlaylist: (SearchResult.Playlist) -> Unit = {},
) {
    val context = LocalContext.current
    val container = context.appContainer
    val vm = viewModel { SearchViewModel(container) }
    var filterSheet by remember { mutableStateOf(false) }
    if (filterSheet) SearchFilterSheet(vm.filters, onApply = vm::applyFilters) { filterSheet = false }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) vm.submit(text)
    }
    val startVoice = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, tr("Search YouTube"))
            .apply {
                // Listen for Thai and English at once: the app's language first, the other as a second
                // language. Android 14+ detects which one is spoken; Google's recognizer also honors
                // the additional-languages extra on older versions.
                val primary = xyz.jeng.jengtube.i18n.I18n.speechTag
                    ?: if (java.util.Locale.getDefault().language == "th") "th-TH" else "en-US"
                val languages = listOf(primary) + listOf("th-TH", "en-US").filter { it != primary }
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primary)
                putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", languages.drop(1).toTypedArray())
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, ArrayList(languages))
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, ArrayList(languages))
                }
            }
        try {
            voice.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, tr("Voice search isn't available on this phone"), Toast.LENGTH_SHORT).show()
        }
    }
    val history by vm.history.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) { if (vm.submitted == null) focus.requestFocus() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Back")) }
                },
                title = {
                    // Compact pill (a TextField here is 56dp tall with the app bar's 22sp title text).
                    BasicTextField(
                        value = vm.query,
                        onValueChange = vm::onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.onSurface),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); vm.submit() }),
                        modifier = Modifier.fillMaxWidth().padding(end = 12.dp).height(40.dp).focusRequester(focus),
                        decorationBox = { inner ->
                            Row(
                                Modifier.fillMaxSize().background(Surface2, RoundedCornerShape(20.dp)).padding(start = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) {
                                    if (vm.query.isEmpty()) {
                                        Text(
                                            tr("Search YouTube"),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    inner()
                                }
                                if (vm.query.isNotEmpty()) {
                                    IconButton(onClick = { vm.onQueryChange(""); focus.requestFocus() }, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Outlined.Close, contentDescription = tr("Clear"), modifier = Modifier.size(20.dp))
                                    }
                                }
                                IconButton(onClick = startVoice, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.Mic, contentDescription = tr("Search with your voice"), modifier = Modifier.size(20.dp))
                                }
                                // After a search: ⋮ opens the filters (type, duration, upload date, sort).
                                // A red dot shows when any filter is on.
                                if (vm.submitted != null) {
                                    IconButton(onClick = { keyboard?.hide(); filterSheet = true }, modifier = Modifier.size(40.dp)) {
                                        Box {
                                            Icon(
                                                Icons.Filled.MoreVert,
                                                contentDescription = tr("Search filters"),
                                                modifier = Modifier.size(20.dp),
                                            )
                                            if (vm.filters.activeCount > 0) {
                                                Box(
                                                    Modifier
                                                        .align(Alignment.TopEnd)
                                                        .size(8.dp)
                                                        .background(xyz.jeng.jengtube.ui.theme.JengRed, androidx.compose.foundation.shape.CircleShape),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        },
                    )
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (vm.submitted == null) {
                val entries: List<Pair<String, Boolean>> =
                    if (vm.query.isBlank()) history.map { it.query to true }
                    else vm.suggestions.map { it to false }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(entries, key = { it.first + it.second }) { (text, fromHistory) ->
                        SuggestionRow(
                            text = text,
                            fromHistory = fromHistory,
                            onClick = { keyboard?.hide(); vm.submit(text) },
                            onFill = { vm.onQueryChange(text) },
                            onDelete = { vm.deleteHistory(text) },
                        )
                    }
                }
            } else {
                androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        when {
                            vm.loading -> LoadingBox()
                            vm.error != null -> MessageBox(tr("Search failed"), vm.error, tr("Retry"), { vm.submit() })
                            vm.results.isEmpty() -> MessageBox(tr("No results"), tr("Try different words or filters."))
                            else -> ResultsList(vm, onPlay, onOpenChannel, onOpenPlaylist)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultsList(
    vm: SearchViewModel,
    onPlay: (VideoItem) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenPlaylist: (SearchResult.Playlist) -> Unit,
) {
    val listState = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd) { if (nearEnd) vm.loadMore() }

    val hidden by LocalContext.current.appContainer.feedFilter.hidden.collectAsState()
    FeedGrid(listState, Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp)) {
        vm.corrected?.let { fixed ->
            fullWidthItem {
                Text(
                    tr("Showing results for \"%s\"", fixed),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        gridItems(
            vm.results.filter { r ->
                when (r) {
                    is SearchResult.Video -> hidden.visible(r.item)
                    is SearchResult.Channel -> !hidden.isBlocked(r.url, r.name)
                    is SearchResult.Playlist -> true
                }
            },
            key = { it.key },
            // Channels and playlists are rows: they take the whole width of the grid.
            span = { if (it is SearchResult.Video) GridItemSpan(1) else GridItemSpan(maxLineSpan) },
        ) { result ->
            when (result) {
                is SearchResult.Video -> VideoCard(result.item) { onPlay(result.item) }
                is SearchResult.Channel -> ChannelResultRow(result) { onOpenChannel(result.url) }
                is SearchResult.Playlist -> PlaylistRow(result) { onOpenPlaylist(result) }
            }
        }
        if (vm.loadingMore) {
            fullWidthItem { LoadingBox(Modifier.fillMaxWidth().padding(16.dp)) }
        }
    }
}

@Composable
private fun SuggestionRow(
    text: String,
    fromHistory: Boolean,
    onClick: () -> Unit,
    onFill: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (fromHistory) Icons.Outlined.History else Icons.Outlined.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Text(text, modifier = Modifier.weight(1f).padding(vertical = 14.dp), maxLines = 1)
        if (fromHistory) {
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Close, contentDescription = tr("Remove")) }
        }
        IconButton(onClick = onFill) { Icon(Icons.Outlined.NorthWest, contentDescription = tr("Fill in")) }
    }
}

