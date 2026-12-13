package xyz.jeng.jengtube.ui.components

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.data.db.WatchHistoryEntry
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

/** "Continue watching": videos you started but didn't finish, with how far you got. */
@Composable
fun ContinueWatchingRow(entries: List<WatchHistoryEntry>, onPlay: (WatchHistoryEntry) -> Unit) {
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
            items(entries, key = { "cw-" + it.videoId }) { entry ->
                Column(Modifier.width(200.dp).clickable { onPlay(entry) }) {
                    Thumbnail(
                        entry.thumbnailUrl,
                        entry.durationSeconds,
                        isLive = false,
                        modifier = Modifier.fillMaxWidth(),
                        progress = entry.positionMs / (entry.durationSeconds * 1000f),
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
            }
        }
    }
}
