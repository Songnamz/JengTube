package xyz.jeng.jengtube.ui.account

import xyz.jeng.jengtube.i18n.tr

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.account.Playlist
import xyz.jeng.jengtube.account.Rating
import xyz.jeng.jengtube.appContainer

/** Like / dislike / subscription state of the open video, for the signed-in account. */
@Stable
class VideoAccountState {
    var rating by mutableStateOf(Rating.NONE)
    var subscriptionId by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
}

/** Channel id from a channel URL like https://www.youtube.com/channel/UC... */
fun channelIdOf(url: String?): String? =
    url?.substringAfter("/channel/", "")?.substringBefore('/')?.substringBefore('?')?.takeIf { it.startsWith("UC") }

@Composable
fun rememberVideoAccountState(videoId: String?, channelUrl: String?): VideoAccountState {
    val account = LocalContext.current.appContainer.account
    val signedIn by account.state.collectAsStateWithLifecycle()
    val state = remember(videoId) { VideoAccountState() }
    LaunchedEffect(videoId, channelUrl, signedIn is AccountState.SignedIn) {
        if (videoId == null || signedIn !is AccountState.SignedIn) return@LaunchedEffect
        runCatching { state.rating = account.api.rating(videoId) }
        channelIdOf(channelUrl)?.let { id -> runCatching { state.subscriptionId = account.api.subscriptionId(id) } }
    }
    return state
}

/** Toggle like/dislike, subscribe/unsubscribe; errors are shown as toasts. */
@Composable
fun rememberVideoAccountActions(state: VideoAccountState): VideoAccountActions {
    val context = LocalContext.current
    val account = context.appContainer.account
    val scope = rememberCoroutineScope()
    val require = rememberRequireSignIn()
    return remember(state) {
        object : VideoAccountActions {
            override fun rate(videoId: String, rating: Rating) = require(tr("rate videos")) {
                val new = if (state.rating == rating) Rating.NONE else rating
                val old = state.rating
                state.rating = new
                scope.launch {
                    runCatching { account.api.rate(videoId, new) }.onFailure {
                        state.rating = old
                        Toast.makeText(context, it.message, Toast.LENGTH_LONG).show()
                    }
                }
            }

            override fun toggleSubscribe(channelUrl: String?) = require(tr("subscribe")) {
                val channelId = channelIdOf(channelUrl)
                if (channelId == null) {
                    Toast.makeText(context, tr("Couldn't find this channel"), Toast.LENGTH_SHORT).show()
                } else if (!state.busy) {
                    state.busy = true
                    scope.launch {
                        runCatching {
                            val sub = state.subscriptionId
                            if (sub != null) {
                                account.api.unsubscribe(sub)
                                state.subscriptionId = null
                            } else {
                                state.subscriptionId = account.api.subscribe(channelId)
                            }
                        }.onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                        state.busy = false
                    }
                }
            }
        }
    }
}

interface VideoAccountActions {
    fun rate(videoId: String, rating: Rating)
    fun toggleSubscribe(channelUrl: String?)
}

/** Bottom sheet: pick one of your playlists (or make a new one) to save the video to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveToPlaylistSheet(videoId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val api = context.appContainer.account.api
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<Playlist>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { api.myPlaylists() }
            .onSuccess { playlists = it }
            .onFailure { error = it.message }
    }

    fun save(playlist: Playlist) {
        scope.launch {
            runCatching { api.addToPlaylist(playlist.id, videoId) }
                .onSuccess { Toast.makeText(context, tr("Saved to %s", playlist.title), Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
            onDismiss()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(tr("Save to playlist"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            ListItem(
                headlineContent = { Text(tr("New playlist")) },
                leadingContent = { Icon(Icons.Outlined.Add, null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { creating = true },
            )
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
                playlists == null -> CircularProgressIndicator(Modifier.padding(20.dp))
                else -> LazyColumn {
                    items(playlists!!, key = { it.id }) { playlist ->
                        ListItem(
                            headlineContent = { Text(playlist.title) },
                            supportingContent = { Text(tr("%d videos", playlist.count)) },
                            leadingContent = { Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { save(playlist) },
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(tr("New playlist")) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(tr("Name")) }) },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        creating = false
                        scope.launch {
                            runCatching { api.createPlaylist(name.trim()) }
                                .onSuccess { save(it) }
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                        }
                    },
                ) { Text(tr("Create (private)")) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(tr("Cancel")) } },
        )
    }
}
