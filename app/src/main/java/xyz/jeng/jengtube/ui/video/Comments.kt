@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.CommentItem
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.theme.Surface2

/** A video's comments, loaded page by page; replies load when opened. */
@Stable
class CommentsState(private val repo: YoutubeRepository, private val url: String, private val scope: CoroutineScope) {
    val items = mutableStateListOf<CommentItem>()
    var count by mutableStateOf(-1)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var disabled by mutableStateOf(false)
        private set
    private var nextPage: Page? = null
    private var started = false
    val hasMore get() = nextPage != null

    /** Replies per comment id, and their next pages. */
    val replies = mutableStateMapOf<String, List<CommentItem>>()
    private val replyPages = mutableMapOf<String, Page?>()
    val loadingReplies = mutableStateMapOf<String, Boolean>()

    fun start() {
        if (started) return
        started = true
        load()
    }

    fun retry() {
        error = null
        if (items.isEmpty()) load() else loadMore()
    }

    private fun load() {
        loading = true
        scope.launch {
            try {
                val page = repo.comments(url)
                items.addAll(page.items)
                count = page.count
                disabled = page.disabled
                nextPage = page.nextPage
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    fun loadMore() {
        val page = nextPage ?: return
        if (loading) return
        loading = true
        scope.launch {
            try {
                val more = repo.moreComments(url, page)
                val known = items.map { it.id }.toSet()
                items.addAll(more.items.filter { it.id !in known })
                nextPage = more.nextPage
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    fun loadReplies(comment: CommentItem) {
        val page = if (comment.id in replyPages) replyPages[comment.id] else comment.repliesPage
        if (page == null || loadingReplies[comment.id] == true) return
        loadingReplies[comment.id] = true
        scope.launch {
            try {
                val more = repo.moreComments(url, page)
                replies[comment.id] = replies[comment.id].orEmpty() + more.items
                replyPages[comment.id] = more.nextPage
            } catch (_: Exception) {
                // Leave the button so it can be tapped again.
            } finally {
                loadingReplies[comment.id] = false
            }
        }
    }

    fun hideReplies(comment: CommentItem) {
        replies.remove(comment.id)
        replyPages.remove(comment.id)
    }

    fun moreRepliesLeft(comment: CommentItem) = replyPages[comment.id] != null
}

@Composable
fun rememberCommentsState(url: String): CommentsState {
    val repo = LocalContext.current.appContainer.youtube
    val scope = rememberCoroutineScope()
    return remember(url) { CommentsState(repo, url, scope) }
}

/** The "Comments" card under the video: the count and the top comment. Tap opens all of them. */
@Composable
fun CommentsPreview(state: CommentsState, onOpen: () -> Unit) {
    LaunchedEffect(state) { state.start() }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .background(Surface2, RoundedCornerShape(12.dp))
            .clickable(enabled = !state.disabled, onClick = onOpen)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Comments"), style = MaterialTheme.typography.titleSmall)
            if (state.count > 0) {
                Text(
                    "  " + Format.compactNumber(state.count.toLong()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val first = state.items.firstOrNull()
        when {
            state.disabled -> PreviewText(tr("Comments are turned off"))
            first != null -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(first.authorAvatarUrl, size = 24, name = first.author)
                Text(
                    first.text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            state.loading -> PreviewText(tr("Loading…"))
            state.error != null -> PreviewText(tr("Couldn't load comments. Tap to try again."))
            else -> PreviewText(tr("No comments yet"))
        }
    }
}

@Composable
private fun PreviewText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
fun CommentsSheet(state: CommentsState, onDismiss: () -> Unit) {
    LaunchedEffect(state) { if (state.error != null) state.retry() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxHeight(0.92f)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Comments"), style = MaterialTheme.typography.titleMedium)
                if (state.count > 0) {
                    Text(
                        "  " + Format.compactNumber(state.count.toLong()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            LazyColumn(
                Modifier.fillMaxWidth().navigationBarsPadding(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(state.items, key = { "c-" + it.id }) { comment ->
                    CommentRow(comment, avatarSize = 36)
                    val replies = state.replies[comment.id]
                    if (replies != null) {
                        replies.forEach { reply ->
                            Box(Modifier.padding(start = 48.dp)) { CommentRow(reply, avatarSize = 24) }
                        }
                    }
                    if (comment.replyCount > 0 && comment.repliesPage != null) {
                        val busy = state.loadingReplies[comment.id] == true
                        Row(Modifier.padding(start = 56.dp)) {
                            when {
                                busy -> CircularProgressIndicator(Modifier.padding(8.dp).size(18.dp), strokeWidth = 2.dp)
                                replies == null -> TextButton(onClick = { state.loadReplies(comment) }) {
                                    Text(
                                        if (comment.replyCount == 1) tr("1 reply") else tr("%s replies", Format.compactNumber(comment.replyCount.toLong())),
                                        color = Color(0xFF3EA6FF),
                                    )
                                }
                                else -> {
                                    if (state.moreRepliesLeft(comment)) {
                                        TextButton(onClick = { state.loadReplies(comment) }) { Text(tr("Show more replies"), color = Color(0xFF3EA6FF)) }
                                    }
                                    TextButton(onClick = { state.hideReplies(comment) }) { Text(tr("Hide replies"), color = Color(0xFF3EA6FF)) }
                                }
                            }
                        }
                    }
                }
                item {
                    LaunchedEffect(state.items.size, state.hasMore) { if (state.hasMore && state.error == null) state.loadMore() }
                    Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                        when {
                            state.loading -> CircularProgressIndicator(Modifier.size(28.dp))
                            state.error != null -> TextButton(onClick = state::retry) { Text(tr("Couldn't load comments. Try again")) }
                            state.disabled -> Text(tr("Comments are turned off"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            state.items.isEmpty() -> Text(tr("No comments yet"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: CommentItem, avatarSize: Int) {
    var expanded by remember(comment.id) { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(comment.authorAvatarUrl, size = avatarSize, name = comment.author)
        Column(Modifier.weight(1f)) {
            if (comment.pinned) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.PushPin, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        " " + tr("Pinned"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    comment.author,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (comment.byUploader) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (comment.byUploader) {
                        Modifier.background(Color(0xFFAAAAAA), RoundedCornerShape(50)).padding(horizontal = 6.dp)
                    } else Modifier,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Format.uploaded(comment.published)?.let {
                    Text(
                        " · $it",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Text(
                comment.text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ThumbUp, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                if (comment.likeCount > 0) {
                    Text(
                        "  " + Format.compactNumber(comment.likeCount.toLong()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (comment.hearted) {
                    Icon(Icons.Filled.Favorite, tr("Hearted by the creator"), Modifier.padding(start = 12.dp).size(14.dp), tint = Color(0xFFFF4E45))
                }
            }
        }
    }
}
