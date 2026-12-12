@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.home

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.HomeCategory
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MainTopBar
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoCard

class HomeViewModel(private val repo: YoutubeRepository) : ViewModel() {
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

    private val cache = mutableMapOf<String, List<VideoItem>>()

    init {
        load(selected)
    }

    fun select(category: HomeCategory) {
        selected = category
        load(category)
    }

    fun refresh() = load(selected, refresh = true)

    private fun load(category: HomeCategory, refresh: Boolean = false) {
        val cached = cache[category.kioskId]
        if (cached != null && !refresh) {
            items = cached
            error = null
            loading = false
            return
        }
        if (refresh) refreshing = true else loading = true
        error = null
        viewModelScope.launch {
            try {
                val page = repo.kiosk(category.kioskId)
                cache[category.kioskId] = page.items
                if (selected == category) items = page.items
            } catch (e: Exception) {
                if (selected == category) error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
                refreshing = false
            }
        }
    }
}

@Composable
fun HomeScreen(onPlay: (VideoItem) -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    val container = LocalContext.current.appContainer
    val vm = viewModel { HomeViewModel(container.youtube) }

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
                when {
                    vm.loading -> LoadingBox()
                    vm.error != null -> MessageBox(
                        "Couldn't load videos",
                        vm.error,
                        actionLabel = "Retry",
                        onAction = vm::refresh,
                    )
                    vm.items.isEmpty() -> MessageBox("Nothing here right now", "Pull down to refresh.")
                    else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp)) {
                        items(vm.items, key = { it.id }) { item -> VideoCard(item) { onPlay(item) } }
                    }
                }
            }
        }
    }
}

