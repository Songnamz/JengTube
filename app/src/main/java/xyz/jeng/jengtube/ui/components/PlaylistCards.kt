package xyz.jeng.jengtube.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.i18n.tr

/** A playlist's picture: a stack of cards like YouTube's, with the number of videos (or "Mix"). */
@Composable
fun PlaylistThumbnail(thumbnailUrl: String?, videoCount: Long, isMix: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth(0.9f).height(3.dp)
                .background(Color.White.copy(alpha = 0.35f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
        )
        Box(Modifier.padding(top = 2.dp)) {
            Thumbnail(thumbnailUrl, durationSeconds = 0, isLive = false, modifier = Modifier.fillMaxWidth(), corner = 8)
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (isMix) Icons.Filled.Sensors else Icons.AutoMirrored.Outlined.PlaylistPlay,
                    null,
                    Modifier.size(14.dp),
                    tint = Color.White,
                )
                val label = if (isMix) tr("Mix") else if (videoCount > 0) videoCount.toString() else ""
                if (label.isNotEmpty()) Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** A playlist, album or mix across the width of a list. */
@Composable
fun PlaylistRow(playlist: SearchResult.Playlist, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaylistThumbnail(playlist.thumbnailUrl, playlist.videoCount, playlist.isMix, Modifier.width(168.dp))
        Column(Modifier.weight(1f)) {
            Text(playlist.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                Format.metaLine(playlist.channelName, if (playlist.isMix) tr("Mix") else tr("Playlist")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** A mix among the big video cards of a feed. */
@Composable
fun MixCard(mix: SearchResult.Playlist, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 16.dp)) {
        PlaylistThumbnail(mix.thumbnailUrl, mix.videoCount, isMix = true, modifier = Modifier.fillMaxWidth())
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
            Text(mix.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                mix.channelName.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** A video in a sideways row. Long press for the video menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SmallVideoCard(item: VideoItem, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(Modifier.width(168.dp).combinedClickable(onClick = onClick, onLongClick = { menu = true })) {
            Thumbnail(item.thumbnailUrl, item.durationSeconds, item.isLive, Modifier.fillMaxWidth(), corner = 8)
            SmallCardText(item.title, Format.metaLine(Format.views(item.viewCount), Format.uploaded(item.uploadedText)))
        }
        VideoMenuDropdown(item, menu) { menu = it }
    }
}

/** A playlist or album in a sideways row. */
@Composable
fun SmallPlaylistCard(playlist: SearchResult.Playlist, onClick: () -> Unit) {
    Column(Modifier.width(168.dp).clickable(onClick = onClick)) {
        PlaylistThumbnail(playlist.thumbnailUrl, playlist.videoCount, playlist.isMix, Modifier.fillMaxWidth())
        SmallCardText(playlist.title, if (playlist.isMix) tr("Mix") else tr("Playlist"))
    }
}

@Composable
private fun SmallCardText(title: String, meta: String) {
    Text(
        title,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 6.dp),
    )
    Text(
        meta,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
