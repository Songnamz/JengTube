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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.ui.components.LoadingBox
import xyz.jeng.jengtube.ui.components.MessageBox
import xyz.jeng.jengtube.ui.components.VideoRow

/** One of your playlists, or your liked videos ([LIKED]). */
@Composable
fun PlaylistScreen(playlistId: String, title: String, onBack: () -> Unit, onPlay: (VideoItem) -> Unit, public: Boolean = false) {
    val container = LocalContext.current.appContainer
    val vm = androidx.lifecycle.viewmodel.compose.viewModel(key = "playlist-$playlistId-$public") {
        PlaylistViewModel(container.account.api, playlistId, if (public) container.youtube else null)
    }
    val videos = vm.videos
    val error = vm.error

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when {
            error != null -> MessageBox(tr("Couldn't open this playlist"), error, modifier = modifier)
            videos == null -> LoadingBox(modifier)
            videos!!.isEmpty() -> MessageBox(tr("No videos here yet"), null, modifier = modifier)
            else -> LazyColumn(modifier) {
                item { PlayAllRow { shuffle -> container.playback.playAll(videos!!, shuffle) } }
                items(videos!!, key = { it.id }) { item ->
                    VideoRow(item) { onPlay(item) }
                }
            }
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

    init {
        viewModelScope.launch {
            runCatching {
                when {
                    publicSource != null -> publicSource.playlist(playlistId)
                    playlistId == LIKED -> api.likedVideos()
                    else -> api.playlistVideos(playlistId)
                }
            }
                .onSuccess { videos = it }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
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
