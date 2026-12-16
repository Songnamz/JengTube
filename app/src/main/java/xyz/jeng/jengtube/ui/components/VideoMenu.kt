package xyz.jeng.jengtube.ui.components

import xyz.jeng.jengtube.i18n.tr
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.VideoItem

/**
 * The "⋮" button of a video card, with Play next / Add to queue.
 * [expanded] is shared with the card so a long press opens the same menu.
 */
@Composable
fun VideoMenuButton(item: VideoItem, expanded: Boolean, hideable: Boolean = false, onExpandedChange: (Boolean) -> Unit) {
    Box {
        IconButton(onClick = { onExpandedChange(true) }, modifier = Modifier.size(36.dp)) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = tr("More"),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        VideoMenuDropdown(item, expanded, hideable, onExpandedChange)
    }
}

/**
 * The video menu on its own, for a card that opens it with a long press. Place it in a Box with the
 * card so it drops down from there.
 */
@Composable
fun VideoMenuDropdown(item: VideoItem, expanded: Boolean, hideable: Boolean = false, onExpandedChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val playback = context.appContainer.playback
    DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
        DropdownMenuItem(
            text = { Text(tr("Play next")) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null) },
            onClick = {
                onExpandedChange(false)
                val idle = playback.state.value.videoId == null
                playback.queueNext(item)
                if (!idle) Toast.makeText(context, tr("Plays next"), Toast.LENGTH_SHORT).show()
            },
        )
        DropdownMenuItem(
            text = { Text(tr("Add to queue")) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, null) },
            onClick = {
                onExpandedChange(false)
                val idle = playback.state.value.videoId == null
                playback.addToQueue(item)
                if (!idle) Toast.makeText(context, tr("Added to queue"), Toast.LENGTH_SHORT).show()
            },
        )
        if (!item.isLive) {
            DropdownMenuItem(
                text = { Text(tr("Start mix")) },
                leadingIcon = { Icon(Icons.Filled.Sensors, null) },
                onClick = {
                    onExpandedChange(false)
                    playback.startMix(item)
                },
            )
        }
        if (hideable) {
            val filter = context.appContainer.feedFilter
            DropdownMenuItem(
                text = { Text(tr("Not interested")) },
                leadingIcon = { Icon(Icons.Outlined.VisibilityOff, null) },
                onClick = {
                    onExpandedChange(false)
                    filter.hideVideo(item)
                    Toast.makeText(context, tr("You won't see this video again"), Toast.LENGTH_SHORT).show()
                },
            )
            DropdownMenuItem(
                text = { Text(tr("Don't recommend channel")) },
                leadingIcon = { Icon(Icons.Outlined.PersonOff, null) },
                onClick = {
                    onExpandedChange(false)
                    filter.hideChannel(item)
                    Toast.makeText(context, tr("You won't see this channel in recommendations"), Toast.LENGTH_SHORT).show()
                },
            )
        }
        if (item.channelName.isNotBlank() && !context.appContainer.account.isMyChannel(item.channelUrl)) {
            DropdownMenuItem(
                text = { Text(tr("Block channel")) },
                leadingIcon = { Icon(Icons.Outlined.Block, null) },
                onClick = {
                    onExpandedChange(false)
                    context.appContainer.feedFilter.block(item.channelUrl, item.channelName, item.channelAvatarUrl)
                    Toast.makeText(context, tr("Blocked %s. Undo in Settings > Blocked and hidden.", item.channelName), Toast.LENGTH_LONG).show()
                },
            )
        }
    }
}
