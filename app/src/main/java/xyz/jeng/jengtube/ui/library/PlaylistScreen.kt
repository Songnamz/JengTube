@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.library

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.PlaylistThumbnail
import xyz.jeng.jengtube.ui.components.VideoRow

/** A playlist or album: yours, your liked videos ([LIKED]) or, when [public], anyone's. */
@Composable
fun PlaylistScreen(
    playlistId: String,
    title: String,
    onBack: () -> Unit,
    public: Boolean = false,
    onOpenChannel: (String) -> Unit = {},
) {
    val container = LocalContext.current.appContainer
    val vm = androidx.lifecycle.viewmodel.compose.viewModel(key = "playlist-$playlistId-$public") {
        PlaylistViewModel(container.account.api, playlistId, if (public) container.youtube else null)
    }
    val hidden by container.feedFilter.hidden.collectAsState()
    val videos = vm.videos?.filter(hidden::visible)
    val error = vm.error
    val info = vm.info
    val name = info?.title?.ifBlank { null } ?: title

    fun play(start: VideoItem?, shuffle: Boolean) =
        container.playback.playPlaylist(playlistId, name, videos.orEmpty(), start, shuffle, vm.more)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when {
            error != null -> MessageBox(tr("Couldn't open this playlist"), error, modifier = modifier)
            videos == null -> LoadingBox(modifier)
            videos.isEmpty() -> MessageBox(tr("No videos here yet"), null, modifier = modifier)
            else -> LazyColumn(modifier) {
                item(key = "header") {
                    PlaylistHeader(
                        name = name,
                        thumbnailUrl = info?.thumbnailUrl ?: videos.first().thumbnailUrl,
                        count = info?.videoCount?.takeIf { it > 0 } ?: videos.size.toLong(),
                        info = info,
                        onOpenChannel = onOpenChannel,
                    )
                }
                item(key = "play") { PlayAllRow { shuffle -> play(null, shuffle) } }
                items(videos, key = { it.id }) { item ->
                    VideoRow(item) { play(item, false) }
                }
                if (vm.loadingMore) item(key = "more") { LoadingBox(Modifier.fillMaxWidth().padding(16.dp)) }
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    name: String,
    thumbnailUrl: String?,
    count: Long,
    info: YoutubeRepository.PlaylistPage?,
    onOpenChannel: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        PlaylistThumbnail(thumbnailUrl, count, isMix = false, modifier = Modifier.fillMaxWidth())
        Text(name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp))
        val owner = info?.channelName
        val ownerUrl = info?.channelUrl
        if (owner != null) {
            Text(
                owner,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clickable(enabled = ownerUrl != null) { ownerUrl?.let(onOpenChannel) }
                    .padding(vertical = 4.dp),
            )
        }
        Text(
            tr("%d videos", count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!info?.description.isNullOrBlank()) {
            Text(
                info?.description.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (open) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { open = !open }.padding(top = 6.dp),
            )
        }
    }
}

const val LIKED = "liked"

/** Keeps the playlist's videos while it's in the back stack, so going back is instant. */
/** [publicSource] set: a public playlist (from search), read without signing in. */
class PlaylistViewModel(
    api: xyz.jeng.jengtube.account.YoutubeDataApi,
    playlistId: String,
    publicSource: xyz.jeng.jengtube.data.YoutubeRepository? = null,
) : androidx.lifecycle.ViewModel() {
    var videos by mutableStateOf<List<VideoItem>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Title, owner and description of a public playlist. */
    var info by mutableStateOf<YoutubeRepository.PlaylistPage?>(null)
        private set
    /** Where the rest is, while it's still loading (or for very long playlists). */
    var more by mutableStateOf<org.schabi.newpipe.extractor.Page?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            try {
                if (publicSource != null) {
                    loadPublic(publicSource, playlistId)
                } else {
                    videos = (if (playlistId == LIKED) api.likedVideos() else api.playlistVideos(playlistId)).distinctBy { it.id }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // What's already on screen stays.
                if (videos == null) error = e.message ?: e.javaClass.simpleName
            } finally {
                loadingMore = false
            }
        }
    }

    /** The first videos show at once, the others as they come. */
    private suspend fun loadPublic(source: YoutubeRepository, id: String) {
        val page = source.playlistPage(id)
        info = page
        videos = page.videos
        more = page.nextPage
        loadingMore = true
        while (true) {
            val next = more ?: break
            val known = videos.orEmpty()
            if (known.size >= 500) break
            val part = source.playlistMore(id, null, next)
            videos = (known + part.items).distinctBy { it.id }
            more = part.nextPage
        }
    }
}

/** "Play all" and "Shuffle" above a list of videos. */
@Composable
fun PlayAllRow(onPlay: (shuffle: Boolean) -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.material3.Button(onClick = { onPlay(false) }) {
            Icon(androidx.compose.material.icons.Icons.Filled.PlayArrow, null)
            androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
            Text(tr("Play all"))
        }
        androidx.compose.material3.OutlinedButton(onClick = { onPlay(true) }) {
            Icon(androidx.compose.material.icons.Icons.Filled.Shuffle, null)
            androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
            Text(tr("Shuffle"))
        }
    }
}
