package xyz.jeng.jengtube.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
import xyz.jeng.jengtube.data.toVideoItem
import xyz.jeng.jengtube.i18n.tr

/** A video card is at least this wide: phones get one column, tablets and landscape get more. */
private val CARD_MIN_WIDTH = 340.dp

/**
 * The feed layout used by Home, Subscriptions and Search: a single list on phones, a grid of
 * cards on wider screens. [content] gets the visible height, for full-screen messages.
 */
@Composable
fun FeedGrid(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: LazyGridScope.(viewportHeight: Dp) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val columns = (maxWidth / CARD_MIN_WIDTH).toInt().coerceAtLeast(1)
        val height = maxHeight
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = if (columns > 1) PaddingValues(horizontal = 12.dp) else contentPadding,
            horizontalArrangement = Arrangement.spacedBy(if (columns > 1) 12.dp else 0.dp),
        ) {
            content(height)
        }
    }
}

/** An item that spans the whole row (headings, messages, sideways rows). */
fun LazyGridScope.fullWidthItem(key: Any? = null, content: @Composable LazyGridItemScope.() -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)

/**
 * "Continue watching": videos you started but didn't finish, with how far you got. A long press
 * opens the video menu (Play next, Add to queue, Not interested, Don't recommend channel, Block
 * channel); videos hidden that way leave the row.
 */
@Composable
fun ContinueWatchingRow(entries: List<WatchHistoryEntry>, onPlay: (WatchHistoryEntry) -> Unit) {
    val hidden by LocalContext.current.appContainer.feedFilter.hidden.collectAsState()
    val shown = entries.filter { hidden.allows(it.toVideoItem()) }
    if (shown.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(
            tr("Continue watching"),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(shown, key = { "cw-" + it.videoId }) { entry -> ContinueWatchingCard(entry, onPlay) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueWatchingCard(entry: WatchHistoryEntry, onPlay: (WatchHistoryEntry) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(Modifier.width(200.dp).combinedClickable(onClick = { onPlay(entry) }, onLongClick = { menu = true })) {
            Thumbnail(
                entry.thumbnailUrl,
                entry.durationSeconds,
                isLive = false,
                modifier = Modifier.fillMaxWidth(),
                progress = if (entry.durationSeconds > 0) entry.positionMs / (entry.durationSeconds * 1000f) else null,
                corner = 8,
            )
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                entry.channelName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        VideoMenuDropdown(entry.toVideoItem(), menu, hideable = true) { menu = it }
    }
}
