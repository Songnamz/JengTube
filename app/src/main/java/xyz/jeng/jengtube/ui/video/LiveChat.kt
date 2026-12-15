package xyz.jeng.jengtube.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.CommentItem
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.i18n.tr
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.theme.Surface2

/** Ask YouTube for new messages this often. */
private const val POLL_MS = 3_000L

/** After failures wait longer each time, up to this. */
private const val MAX_RETRY_MS = 30_000L

/** Chat switched off (or not started yet): look again after this long. */
private const val NO_CHAT_RETRY_MS = 60_000L

/** Messages kept on screen. More than YouTube repeats when the chat is opened again (about 70). */
private const val MAX_MESSAGES = 200

/** A live stream's chat, newest message first. */
@Stable
class LiveChatState(private val repo: YoutubeRepository, private val url: String) {
    val messages = mutableStateListOf<CommentItem>()
    var status by mutableStateOf(Status.LOADING)
        private set
    private var page: Page? = null

    enum class Status { LOADING, OPEN, OFF, ERROR }

    /** Keeps fetching new messages until cancelled (the chat left the screen). */
    suspend fun run() {
        var failures = 0
        while (true) {
            var wait = POLL_MS
            try {
                val from = page ?: repo.liveChatStart(url, retry = failures > 0)
                if (from == null) {
                    status = Status.OFF
                    wait = NO_CHAT_RETRY_MS
                } else {
                    val more = repo.moreComments(url, from)
                    add(more.items)
                    page = more.nextPage
                    status = Status.OPEN
                    // No next page: the chat closed or the answer was unusable. Open it again, less often.
                    if (more.nextPage == null) wait = backoff(++failures) else failures = 0
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                page = null
                status = Status.ERROR
                wait = backoff(++failures)
            }
            delay(wait)
        }
    }

    private fun backoff(failures: Int) = (POLL_MS shl failures.coerceAtMost(4)).coerceAtMost(MAX_RETRY_MS)

    private fun add(items: List<CommentItem>) {
        val known = messages.mapTo(HashSet()) { it.id }
        val new = items.filter { it.id.isNotEmpty() && it.text.isNotBlank() && known.add(it.id) }
        if (new.isEmpty()) return
        messages.addAll(0, new.asReversed())
        if (messages.size > MAX_MESSAGES) messages.removeRange(MAX_MESSAGES, messages.size)
    }
}

/**
 * The chat under a live video, updating by itself while it's on screen. It stays at the newest
 * message unless you scroll up to read older ones.
 */
@Composable
fun LiveChatPanel(url: String) {
    val repo = LocalContext.current.appContainer.youtube
    val state = remember(url) { LiveChatState(repo, url) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { state.run() }
    }

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var following by remember(state) { mutableStateOf(true) }
    // Only scrolling changes this. New messages push the list along by themselves, so the position
    // alone doesn't tell whether you scrolled away.
    LaunchedEffect(state, list) {
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) following = list.firstVisibleItemIndex == 0
        }
    }
    val newest = state.messages.firstOrNull()?.id
    LaunchedEffect(newest) { if (following && newest != null) list.scrollToItem(0) }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .background(Surface2, RoundedCornerShape(12.dp)),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Color(0xFFFF4E45), CircleShape))
            Text(tr("Live chat"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp))
        }
        if (state.messages.isEmpty()) {
            Text(
                when (state.status) {
                    LiveChatState.Status.LOADING -> tr("Loading…")
                    LiveChatState.Status.OPEN -> tr("No messages yet")
                    LiveChatState.Status.OFF -> tr("Live chat is turned off")
                    LiveChatState.Status.ERROR -> tr("Couldn't load the live chat. Trying again…")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
            return@Column
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().height(380.dp)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                reverseLayout = true,
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(state.messages, key = { it.id }) { ChatRow(it) }
            }
            if (!following) {
                FilledTonalButton(
                    onClick = { scope.launch { list.scrollToItem(0); following = true } },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                ) { Text(tr("Latest messages")) }
            }
        }
    }
}

@Composable
private fun ChatRow(message: CommentItem) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Avatar(message.authorAvatarUrl, size = 24, name = message.author)
        val nameColor = if (message.byUploader) Color(0xFFFFD600) else MaterialTheme.colorScheme.onSurfaceVariant
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.SemiBold)) { append(message.author) }
                append("  ")
                append(message.text)
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
    }
}
