package xyz.jeng.jengtube.ui.components

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.ui.theme.JengRed
import xyz.jeng.jengtube.ui.theme.Surface2

@Composable
fun Thumbnail(
    url: String?,
    durationSeconds: Long,
    isLive: Boolean,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    corner: Int = 12,
) {
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(corner.dp))
            .background(Surface2)
    ) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val badge = if (isLive) tr("LIVE") else Format.duration(durationSeconds)
        if (badge.isNotEmpty()) {
            Text(
                badge,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(if (isLive) JengRed else Color.Black.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        if (progress != null && progress > 0f) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.3f)))
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).background(JengRed))
            }
        }
    }
}

/** Channel picture; without one, the channel's first letter on a colour picked from its name. */
@Composable
fun Avatar(url: String?, size: Int = 36, name: String? = null) {
    val letter = name?.trim()?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
    val palette = listOf(
        Color(0xFFE53935), Color(0xFF8E24AA), Color(0xFF3949AB), Color(0xFF039BE5),
        Color(0xFF00897B), Color(0xFF7CB342), Color(0xFFFB8C00), Color(0xFF6D4C41),
    )
    val tint = if (name.isNullOrBlank()) Surface2 else palette[(name.hashCode() and 0x7fffffff) % palette.size]
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(tint),
        contentAlignment = Alignment.Center,
    ) {
        if (letter != null) {
            Text(
                letter.toString(),
                color = Color.White,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                fontSize = (size * 0.45f).sp,
            )
        }
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Big card used in feeds: full-width thumbnail, avatar, title and meta line. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(item: VideoItem, hideable: Boolean = false, onClick: () -> Unit) {
    val container = LocalContext.current.appContainer
    // Blocked channels are hidden everywhere; recommendations also hide "Not interested".
    val hidden by container.feedFilter.hidden.collectAsState()
    if (if (hideable) !hidden.allows(item) else !hidden.visible(item)) return
    val progress = container.watchProgress.fractions.collectAsState().value[item.id]
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = { menu = true })
            .padding(bottom = 16.dp)
    ) {
        Thumbnail(item.thumbnailUrl, item.durationSeconds, item.isLive, Modifier.fillMaxWidth(), progress = progress, corner = 0)
        Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp), verticalAlignment = Alignment.Top) {
            Avatar(item.channelAvatarUrl, name = item.channelName)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    Format.metaLine(item.channelName, Format.views(item.viewCount), Format.uploaded(item.uploadedText)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            VideoMenuButton(item, menu, hideable = hideable) { menu = it }
        }
    }
}

/** Compact row card used for related videos and history. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRow(
    title: String,
    channel: String,
    meta: String?,
    thumbnailUrl: String?,
    durationSeconds: Long,
    isLive: Boolean,
    onClick: () -> Unit,
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Thumbnail(thumbnailUrl, durationSeconds, isLive, Modifier.width(168.dp), progress = progress, corner = 8)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                Format.metaLine(channel, meta),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        trailing?.invoke()
    }
}

/** [hideable]: a recommendation (Up next), so it offers "Not interested" and disappears once hidden. */
@Composable
fun VideoRow(item: VideoItem, hideable: Boolean = false, onClick: () -> Unit) {
    val container = LocalContext.current.appContainer
    // Blocked channels are hidden everywhere; recommendations also hide "Not interested".
    val hidden by container.feedFilter.hidden.collectAsState()
    if (if (hideable) !hidden.allows(item) else !hidden.visible(item)) return
    val progress = container.watchProgress.fractions.collectAsState().value[item.id]
    var menu by remember { mutableStateOf(false) }
    VideoRow(
        title = item.title,
        channel = item.channelName,
        meta = Format.metaLine(Format.views(item.viewCount), Format.uploaded(item.uploadedText)),
        thumbnailUrl = item.thumbnailUrl,
        durationSeconds = item.durationSeconds,
        isLive = item.isLive,
        onClick = onClick,
        progress = progress,
        onLongClick = { menu = true },
        trailing = { VideoMenuButton(item, menu, hideable = hideable) { menu = it } },
    )
}
