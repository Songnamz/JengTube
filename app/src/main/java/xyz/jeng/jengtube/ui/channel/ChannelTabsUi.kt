package xyz.jeng.jengtube.ui.channel

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import xyz.jeng.jengtube.data.ChannelPost
import xyz.jeng.jengtube.data.ChannelShelf
import xyz.jeng.jengtube.data.ChannelTabKind
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.i18n.tr
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.components.PlaylistRow
import xyz.jeng.jengtube.ui.components.SmallPlaylistCard
import xyz.jeng.jengtube.ui.components.SmallVideoCard
import xyz.jeng.jengtube.ui.components.VideoCard
import xyz.jeng.jengtube.ui.components.VideoMenuDropdown
import xyz.jeng.jengtube.ui.components.VideoRow
import xyz.jeng.jengtube.ui.theme.Background
import xyz.jeng.jengtube.ui.theme.Surface2

private const val SHORTS_PER_ROW = 3

/** The channel's tabs, scrolling sideways when they don't fit. */
@Composable
fun ChannelTabRow(tabs: List<ChannelTabKind>, selected: ChannelTabKind?, onSelect: (ChannelTabKind) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Background)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            tabs.forEach { tab ->
                val on = tab == selected
                Column(
                    Modifier.width(IntrinsicSize.Max).clickable { onSelect(tab) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        tr(tab.label),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) Color.White else Color.Transparent))
                }
            }
        }
        HorizontalDivider(color = Surface2)
    }
}

/** What's in the open tab. */
fun LazyListScope.channelTabItems(
    kind: ChannelTabKind,
    content: ChannelTabContent,
    visible: (VideoItem) -> Boolean,
    onPlay: (VideoItem) -> Unit,
    onOpenPlaylist: (SearchResult.Playlist) -> Unit,
) {
    when (kind) {
        ChannelTabKind.HOME -> itemsIndexed(content.shelves, key = { i, _ -> "shelf-$i" }) { _, shelf ->
            Shelf(shelf, visible, onPlay, onOpenPlaylist)
        }
        ChannelTabKind.SHORTS -> {
            val rows = content.videos.filter(visible).chunked(SHORTS_PER_ROW)
            items(rows, key = { "short-" + it.first().id }) { row ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.forEach { item -> ShortCard(item, Modifier.weight(1f)) { onPlay(item) } }
                    repeat(SHORTS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        ChannelTabKind.POSTS -> items(content.posts, key = { "post-" + it.id }) { post ->
            Post(post, onPlay, onOpenPlaylist)
        }
        else -> {
            items(content.videos, key = { "v-" + it.id }) { item -> VideoRow(item) { onPlay(item) } }
            items(content.playlists, key = { it.key }) { playlist -> PlaylistRow(playlist) { onOpenPlaylist(playlist) } }
        }
    }
}

@Composable
private fun Shelf(
    shelf: ChannelShelf,
    visible: (VideoItem) -> Boolean,
    onPlay: (VideoItem) -> Unit,
    onOpenPlaylist: (SearchResult.Playlist) -> Unit,
) {
    val featured = shelf.videos.firstOrNull()
    if (shelf.featured && featured != null) {
        VideoCard(featured) { onPlay(featured) }
        return
    }
    val videos = shelf.videos.filter(visible)
    val shorts = shelf.shorts.filter(visible)
    if (videos.isEmpty() && shorts.isEmpty() && shelf.playlists.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        val list = shelf.playlistId?.let { id ->
            SearchResult.Playlist(
                id, "https://www.youtube.com/playlist?list=$id", shelf.title, videos.firstOrNull()?.thumbnailUrl,
                videos.firstOrNull()?.channelName, -1,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = list != null) { list?.let(onOpenPlaylist) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                shelf.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (list != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("Show all"))
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(videos, key = { "v-" + it.id }) { item -> SmallVideoCard(item) { onPlay(item) } }
            items(shorts, key = { "s-" + it.id }) { item -> ShortCard(item, Modifier.width(130.dp)) { onPlay(item) } }
            items(shelf.playlists, key = { it.key }) { playlist -> SmallPlaylistCard(playlist) { onOpenPlaylist(playlist) } }
        }
    }
}

/** A Short: an upright picture with its title and views on it. Long press for the video menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortCard(item: VideoItem, modifier: Modifier, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(
        modifier
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(8.dp))
            .background(Surface2)
            .combinedClickable(onClick = onClick, onLongClick = { menu = true }),
    ) {
        AsyncImage(item.thumbnailUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .padding(start = 8.dp, end = 8.dp, top = 24.dp, bottom = 6.dp),
        ) {
            Text(
                item.title,
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val views = Format.views(item.viewCount)
            if (!views.isNullOrEmpty()) Text(views, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        VideoMenuDropdown(item, menu) { menu = it }
    }
}

@Composable
private fun Post(post: ChannelPost, onPlay: (VideoItem) -> Unit, onOpenPlaylist: (SearchResult.Playlist) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        PostBody(post, onPlay, onOpenPlaylist)
        post.shared?.let { shared ->
            Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().background(Surface2, RoundedCornerShape(12.dp))) {
                PostBody(shared, onPlay, onOpenPlaylist)
            }
        }
        if (post.likes != null || post.comments != null) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = MaterialTheme.colorScheme.onSurfaceVariant
                post.likes?.let {
                    Icon(Icons.Outlined.ThumbUp, tr("Like"), Modifier.size(16.dp), tint = tint)
                    Text(it, style = MaterialTheme.typography.bodySmall, color = tint)
                    Spacer(Modifier.width(12.dp))
                }
                post.comments?.let {
                    Icon(Icons.AutoMirrored.Outlined.Comment, tr("Comments"), Modifier.size(16.dp), tint = tint)
                    Text(it, style = MaterialTheme.typography.bodySmall, color = tint)
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 4.dp), color = Surface2)
    }
}

@Composable
private fun PostBody(post: ChannelPost, onPlay: (VideoItem) -> Unit, onOpenPlaylist: (SearchResult.Playlist) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(post.authorAvatarUrl, size = 32, name = post.author)
        Text(
            Format.metaLine(post.author, post.published),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
    if (post.text.isNotBlank()) {
        var open by rememberSaveable(post.id) { mutableStateOf(false) }
        Text(
            post.text,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (open) Int.MAX_VALUE else 6,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
    if (post.images.size == 1) {
        AsyncImage(
            post.images.first(), null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)),
        )
    } else if (post.images.isNotEmpty()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(post.images) { url ->
                AsyncImage(
                    url, null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)).background(Surface2),
                )
            }
        }
    }
    post.video?.let { video -> VideoRow(video) { onPlay(video) } }
    post.playlist?.let { playlist -> PlaylistRow(playlist) { onOpenPlaylist(playlist) } }
    // Polls can be read here; voting needs YouTube itself.
    post.pollChoices.forEach { choice ->
        Text(
            choice,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 3.dp)
                .background(Surface2, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
    post.pollVotes?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}
