@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package xyz.jeng.jengtube.ui.search

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import xyz.jeng.jengtube.data.Format
import xyz.jeng.jengtube.data.SearchDuration
import xyz.jeng.jengtube.data.SearchFilters
import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.SearchSort
import xyz.jeng.jengtube.data.SearchType
import xyz.jeng.jengtube.data.SearchUploadDate
import xyz.jeng.jengtube.ui.components.Avatar
import xyz.jeng.jengtube.ui.theme.Surface2

fun typeLabel(t: SearchType) = when (t) {
    SearchType.VIDEOS -> tr("Videos")
    SearchType.CHANNELS -> tr("Channels")
    SearchType.PLAYLISTS -> tr("Playlists")
}

fun durationLabel(d: SearchDuration) = when (d) {
    SearchDuration.ANY -> tr("Any length")
    SearchDuration.UNDER_4 -> tr("Under 4 minutes")
    SearchDuration.FROM_4_TO_20 -> tr("4–20 minutes")
    SearchDuration.OVER_20 -> tr("Over 20 minutes")
}

fun uploadLabel(u: SearchUploadDate) = when (u) {
    SearchUploadDate.ANY -> tr("Any time")
    SearchUploadDate.HOUR -> tr("Last hour")
    SearchUploadDate.TODAY -> tr("Today")
    SearchUploadDate.WEEK -> tr("This week")
    SearchUploadDate.MONTH -> tr("This month")
    SearchUploadDate.YEAR -> tr("This year")
}

fun sortLabel(s: SearchSort) = when (s) {
    SearchSort.RELEVANCE -> tr("Relevance")
    SearchSort.UPLOAD_DATE -> tr("Upload date")
    SearchSort.VIEWS -> tr("View count")
    SearchSort.RATING -> tr("Rating")
}

private val chipColors @Composable get() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Color.White,
    selectedLabelColor = Color.Black,
)

/** Quick filters above the results: type chips, the active filters, and "Filters" for the rest. */
@Composable
fun FilterChips(filters: SearchFilters, onChange: (SearchFilters) -> Unit, onMore: () -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item {
            FilterChip(
                selected = filters.activeCount > 0,
                onClick = onMore,
                label = { Text(if (filters.activeCount > 0) tr("Filters · %d", filters.activeCount) else tr("Filters")) },
                leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)) },
                colors = chipColors,
            )
        }
        items(SearchType.entries) { type ->
            FilterChip(
                selected = filters.type == type,
                onClick = { onChange(filters.copy(type = type)) },
                label = { Text(typeLabel(type)) },
                colors = chipColors,
            )
        }
    }
}

/** All filters, like YouTube's "Search filters" dialog. Applied with "Apply". */
@Composable
fun SearchFilterSheet(current: SearchFilters, onApply: (SearchFilters) -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(current) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
        Column(
            Modifier
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Search filters"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { draft = SearchFilters() }) { Text(tr("Reset")) }
            }
            Group(tr("Type"), SearchType.entries, draft.type, ::typeLabel) { draft = draft.copy(type = it) }
            val videos = draft.type == SearchType.VIDEOS
            Group(tr("Duration"), SearchDuration.entries, draft.duration, ::durationLabel, enabled = videos) { draft = draft.copy(duration = it) }
            Group(tr("Upload date"), SearchUploadDate.entries, draft.uploadDate, ::uploadLabel, enabled = videos) { draft = draft.copy(uploadDate = it) }
            Group(tr("Sort by"), SearchSort.entries, draft.sort, ::sortLabel) { draft = draft.copy(sort = it) }
            if (!videos) {
                Text(
                    tr("Duration and upload date apply to videos only."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Button(
                onClick = {
                    onApply(draft)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) { Text(tr("Apply")) }
        }
    }
}

@Composable
private fun <T> Group(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                label = { Text(label(option)) },
                colors = chipColors,
            )
        }
    }
}

@Composable
fun ChannelResultRow(channel: SearchResult.Channel, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(120.dp), contentAlignment = Alignment.Center) {
            Avatar(channel.avatarUrl, size = 88, name = channel.name)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                Format.metaLine(
                    Format.subscribers(channel.subscriberCount),
                    if (channel.videoCount > 0) tr("%s videos", Format.compactNumber(channel.videoCount)) else null,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            channel.description?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
fun PlaylistResultRow(playlist: SearchResult.Playlist, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(168.dp)) {
            AsyncImage(
                model = playlist.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Surface2),
            )
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null, Modifier.size(14.dp), tint = Color.White)
                if (playlist.videoCount > 0) {
                    Text(
                        " ${playlist.videoCount}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(playlist.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                Format.metaLine(playlist.channelName, tr("Playlist")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
