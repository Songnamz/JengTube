package xyz.jeng.jengtube.ui.shorts

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.StreamInfo
import xyz.jeng.jengtube.AppContainer
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.player.MediaSourceBuilder
import xyz.jeng.jengtube.player.StreamSelector
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.theme.JengRed
import xyz.jeng.jengtube.ui.video.PlayerSurface
import xyz.jeng.jengtube.ui.video.rememberPlayerProgress

class ShortsViewModel(private val container: AppContainer, context: Context) : ViewModel() {
    private val repo = container.youtube

    /** Its own looping player, separate from the main one (no notification, no background play). */
    val player: ExoPlayer = ExoPlayer.Builder(context)
        // Start as soon as half a second is buffered: Shorts should feel instant.
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(5_000, 20_000, 500, 1_000)
                .build()
        )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true,
        )
        .build()
        .apply { repeatMode = Player.REPEAT_MODE_ONE }

    var items by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var currentId by mutableStateOf<String?>(null)
        private set
    var currentFailed by mutableStateOf(false)
        private set

    private val queries = mutableListOf<String>()
    private val nextPages = mutableMapOf<String, Page?>()
    private var loadingMore = false
    private val infoCache = java.util.concurrent.ConcurrentHashMap<String, StreamInfo>()
    private val prefetching = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var playJob: Job? = null

    init {
        loadFeed()
    }

    fun loadFeed() {
        loading = true
        error = null
        viewModelScope.launch {
            try {
                // A few topics from what you watched, plus general Shorts.
                val history = container.watchHistory.all().first()
                val topics = history.take(12).shuffled().take(3).map { entry ->
                    entry.title.split(" ", "|", "-").filter { it.length > 1 }.take(3).joinToString(" ")
                }.filter { it.isNotBlank() }
                queries.clear()
                queries += topics.map { "$it #shorts" }
                queries += "#shorts"
                nextPages.clear()
                // All searches at once instead of one after another.
                val pages = kotlinx.coroutines.coroutineScope {
                    queries.map { q -> async { q to runCatching { repo.shorts(q) }.getOrNull() } }.awaitAll()
                }
                val found = mutableListOf<VideoItem>()
                for ((q, page) in pages) {
                    if (page == null) continue
                    found += page.items
                    nextPages[q] = page.nextPage
                }
                val feed = found.distinctBy { it.id }.shuffled()
                if (feed.isEmpty()) error = "Couldn't find Shorts right now. Pull down... or tap retry."
                items = feed
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
                log(null, e)
            } finally {
                loading = false
            }
        }
    }

    fun loadMoreIfNeeded(index: Int) {
        if (index < items.size - 4 || loadingMore) return
        loadingMore = true
        viewModelScope.launch {
            try {
                val known = items.map { it.id }.toMutableSet()
                val more = mutableListOf<VideoItem>()
                for (q in queries) {
                    val page = nextPages[q] ?: continue
                    try {
                        val result = repo.shorts(q, page)
                        nextPages[q] = result.nextPage
                        more += result.items.filter { known.add(it.id) }
                    } catch (_: Exception) {
                        nextPages[q] = null
                    }
                }
                items = items + more.shuffled()
            } finally {
                loadingMore = false
            }
        }
    }

    /** Plays the Short shown on screen; prefetches the next one's stream info. */
    fun show(index: Int) {
        val item = items.getOrNull(index) ?: return
        if (item.id == currentId) return
        currentId = item.id
        currentFailed = false
        playJob?.cancel()
        player.stop()
        player.clearMediaItems()
        prefetchAround(index)
        playJob = viewModelScope.launch {
            try {
                val info = infoCache[item.id] ?: repo.streamInfo(item.url).also { infoCache[item.id] = it }
                val quality = StreamSelector.defaultQuality(StreamSelector.qualityOptions(info), "480p")
                val source = withContext(Dispatchers.IO) {
                    MediaSourceBuilder.build(
                        info, quality?.stream, StreamSelector.bestAudio(info), emptyList(),
                        MediaMetadata.Builder().setTitle(info.name).setArtist(info.uploaderName).build(),
                    )
                }
                if (currentId != item.id) return@launch
                player.setMediaSource(source)
                player.prepare()
                player.playWhenReady = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentId == item.id) currentFailed = true
                log(item.url, e)
            }
        }
    }

    /** Looks up the next few Shorts' streams in the background, so swiping to them is instant. */
    private fun prefetchAround(index: Int) {
        for (offset in 1..3) {
            val next = items.getOrNull(index + offset) ?: break
            if (infoCache.containsKey(next.id) || !prefetching.add(next.id)) continue
            viewModelScope.launch {
                try {
                    infoCache[next.id] = repo.streamInfo(next.url)
                } catch (_: Exception) {
                } finally {
                    prefetching.remove(next.id)
                }
            }
        }
    }

    fun togglePlay() {
        if (player.playWhenReady) player.pause() else player.play()
    }

    private fun log(url: String?, e: Exception) {
        viewModelScope.launch {
            container.errorLog.insert(
                ErrorLogEntry(
                    time = System.currentTimeMillis(),
                    videoUrl = url,
                    stage = "shorts",
                    message = e.message ?: e.javaClass.simpleName,
                    stackTrace = e.stackTraceToString(),
                )
            )
        }
    }

    override fun onCleared() {
        player.release()
    }
}

@Composable
fun ShortsScreen() {
    val context = LocalContext.current
    val container = context.appContainer
    val vm = viewModel { ShortsViewModel(container, context.applicationContext) }

    // Shorts take over the sound: pause the main video while this tab is open.
    LaunchedEffect(Unit) { container.playback.activePlayer.pause() }

    // Pause when leaving the tab or the app; resume when coming back.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> vm.player.pause()
                Lifecycle.Event.ON_START -> if (vm.currentId != null && !vm.currentFailed) vm.player.play()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.player.pause()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            vm.loading -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            vm.items.isEmpty() -> MessageBox(
                "No Shorts",
                vm.error ?: "Couldn't find Shorts right now.",
                actionLabel = "Retry",
                onAction = vm::loadFeed,
            )
            else -> ShortsPager(vm)
        }
        Text(
            "Shorts",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.statusBarsPadding().padding(16.dp),
        )
    }
}

@Composable
private fun ShortsPager(vm: ShortsViewModel) {
    val pagerState = rememberPagerState { vm.items.size }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            vm.show(page)
            vm.loadMoreIfNeeded(page)
        }
    }

    VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        val item = vm.items[page]
        val isCurrent = item.id == vm.currentId
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(isCurrent) { detectTapGestures(onTap = { if (isCurrent) vm.togglePlay() }) }
        ) {
            if (isCurrent && !vm.currentFailed) {
                ShortVideo(vm, item)
            } else {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isCurrent && vm.currentFailed) {
                    MessageBox("Couldn't play this Short", "Swipe up for the next one.")
                }
            }
            ShortInfo(item, Modifier.align(Alignment.BottomStart))
        }
    }
}

@Composable
private fun ShortVideo(vm: ShortsViewModel, item: VideoItem) {
    val progress = rememberPlayerProgress(vm.player)
    Box(Modifier.fillMaxSize()) {
        PlayerSurface(vm.player, Modifier.fillMaxSize())
        if (progress.duration == 0L) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else if (!progress.playWhenReady) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "Paused",
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.Center).size(72.dp),
            )
        }
        if (progress.duration > 0) {
            val fraction = (progress.position.toFloat() / progress.duration).coerceIn(0f, 1f)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxWidth(fraction).height(2.dp).background(JengRed))
            }
        }
    }
}

@Composable
private fun ShortInfo(item: VideoItem, modifier: Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
            .padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(item.channelAvatarUrl, size = 32, name = item.channelName)
            Spacer(Modifier.width(8.dp))
            Text(item.channelName, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            item.title,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (item.viewCount >= 0) {
            Text(Format.views(item.viewCount), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
        }
    }
}
