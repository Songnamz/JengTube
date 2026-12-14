@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.subscriptions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.ChannelGroup
import xyz.jeng.jengtube.data.GroupChannel
import xyz.jeng.jengtube.i18n.tr

/** Which groups [channel] is in: tick to add or remove, or make a new group with it. */
@Composable
fun AddToGroupSheet(channel: GroupChannel, onDismiss: () -> Unit) {
    val groups = LocalContext.current.appContainer.channelGroups
    val list by groups.groups.collectAsStateWithLifecycle()
    var newGroup by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                tr("Add %s to a group", channel.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Text(
                tr("Each group gets its own feed in Subscriptions. No Google account needed."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            list.forEach { g ->
                val member = g.contains(channel.id)
                ListItem(
                    headlineContent = { Text(g.name) },
                    supportingContent = { Text(tr("%d channel(s)", g.channels.size)) },
                    trailingContent = { Checkbox(checked = member, onCheckedChange = null) },
                    modifier = Modifier.clickable { groups.setMember(g.id, channel, !member) },
                )
            }
            ListItem(
                headlineContent = { Text(tr("New group")) },
                leadingContent = { Icon(Icons.Outlined.Add, null) },
                modifier = Modifier.clickable { newGroup = true },
            )
        }
    }

    if (newGroup) {
        GroupNameDialog(title = tr("New group"), initial = "", onDismiss = { newGroup = false }) { name ->
            groups.create(name, channel)
            newGroup = false
        }
    }
}

@Composable
fun GroupNameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text(tr("e.g. Thai, Tech, Music")) },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(tr("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/**
 * "All" (your Google subscriptions, when signed in), one chip per group and "New group". Under them,
 * the selected group's size and an Edit button (rename, delete, remove channels).
 */
@Composable
fun GroupChips(
    groups: List<ChannelGroup>,
    selected: String?,
    showAll: Boolean,
    onSelect: (String?) -> Unit,
) {
    val store = LocalContext.current.appContainer.channelGroups
    var editing by remember { mutableStateOf<ChannelGroup?>(null) }
    var renaming by remember { mutableStateOf<ChannelGroup?>(null) }
    var creating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showAll) {
                item(key = "all") { FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(tr("All")) }) }
            }
            items(groups, key = { it.id }) { g ->
                FilterChip(selected = selected == g.id, onClick = { onSelect(g.id) }, label = { Text(g.name) })
            }
            item(key = "new") {
                FilterChip(
                    selected = false,
                    onClick = { creating = true },
                    label = { Text(tr("New group")) },
                    leadingIcon = { Icon(Icons.Outlined.Add, null) },
                )
            }
        }

        val current = groups.firstOrNull { it.id == selected }
        if (current != null) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(
                    tr("%d channel(s)", current.channels.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { editing = current }) { Text(tr("Edit group")) }
            }
        }
    }

    editing?.let { editingGroup ->
        // The live version, so removing a channel shows at once.
        val g = groups.firstOrNull { it.id == editingGroup.id } ?: editingGroup
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(g.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        tr("Add channels with the Add to group button on a channel's page, or long press a channel picture in Subscriptions."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    g.channels.forEach { c ->
                        ListItem(
                            leadingContent = { xyz.jeng.jengtube.ui.components.Avatar(c.avatarUrl, size = 32, name = c.name) },
                            headlineContent = { Text(c.name) },
                            trailingContent = { TextButton(onClick = { store.setMember(g.id, c, false) }) { Text(tr("Remove")) } },
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { renaming = g; editing = null }) { Text(tr("Rename")) }
                        TextButton(onClick = {
                            store.delete(g.id)
                            if (selected == g.id) onSelect(null)
                            editing = null
                        }) { Text(tr("Delete group")) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editing = null }) { Text(tr("Close")) } },
        )
    }
    renaming?.let { g ->
        GroupNameDialog(title = tr("Rename group"), initial = g.name, onDismiss = { renaming = null }) { name ->
            store.rename(g.id, name)
            renaming = null
        }
    }
    if (creating) {
        GroupNameDialog(title = tr("New group"), initial = "", onDismiss = { creating = false }) { name ->
            onSelect(store.create(name).id)
            creating = false
        }
    }
}
