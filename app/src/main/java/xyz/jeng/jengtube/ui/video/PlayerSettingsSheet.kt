@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.video

import xyz.jeng.jengtube.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.Switch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import xyz.jeng.jengtube.player.PlaybackController
import xyz.jeng.jengtube.player.PlaybackUiState
import xyz.jeng.jengtube.player.secondCaptionOptions

private enum class Page { Main, Quality, Speed, Captions, SecondCaptions }

private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private fun speedLabel(speed: Float) = if (speed == 1f) tr("Normal") else "${speed}x".replace(".0x", "x")

@Composable
fun PlayerSettingsSheet(controller: PlaybackController, state: PlaybackUiState, onDismiss: () -> Unit) {
    var page by remember { mutableStateOf(Page.Main) }
    val itemColors = ListItemDefaults.colors(containerColor = Color.Transparent)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp).verticalScroll(rememberScrollState())) {
            when (page) {
                Page.Main -> {
    if (!state.isWeb) {
                    ListItem(
                        headlineContent = { Text(tr("Quality")) },
                        supportingContent = { Text(state.selectedQuality?.label ?: tr("Auto")) },
                        leadingContent = { Icon(Icons.Outlined.HighQuality, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable { page = Page.Quality },
                    )
    }
                    ListItem(
                        headlineContent = { Text(tr("Playback speed")) },
                        supportingContent = { Text(speedLabel(state.speed)) },
                        leadingContent = { Icon(Icons.Outlined.Speed, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable { page = Page.Speed },
                    )
    if (!state.isWeb) {
                    ListItem(
                        headlineContent = { Text(tr("Captions")) },
                        supportingContent = {
                            Text(state.selectedCaption?.label ?: if (state.captions.isEmpty()) tr("Not available") else tr("Off"))
                        },
                        leadingContent = { Icon(Icons.Outlined.ClosedCaption, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable(enabled = state.captions.isNotEmpty()) { page = Page.Captions },
                    )
                    ListItem(
                        headlineContent = { Text(tr("Second captions")) },
                        supportingContent = {
                            Text(
                                state.secondCaption?.label
                                    ?: if (state.captions.isEmpty()) tr("Not available") else tr("Off: show two languages at once")
                            )
                        },
                        leadingContent = { Icon(Icons.Outlined.ClosedCaption, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable(enabled = state.captions.isNotEmpty()) { page = Page.SecondCaptions },
                    )
    }
                    ListItem(
                        headlineContent = { Text(tr("Loop video")) },
                        supportingContent = { Text(if (state.loop) tr("On: this video repeats") else tr("Off")) },
                        leadingContent = { Icon(Icons.Outlined.Repeat, null) },
                        trailingContent = { Switch(checked = state.loop, onCheckedChange = { controller.setLoop(it) }) },
                        colors = itemColors,
                        modifier = Modifier.clickable { controller.setLoop(!state.loop) },
                    )
    if (state.isWeb) {
                    ListItem(
                        headlineContent = { Text(tr("Try native player")) },
                        supportingContent = { Text(tr("Play this video with JengTube's own player again")) },
                        leadingContent = { Icon(Icons.Outlined.Language, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable {
                            controller.tryNative()
                            onDismiss()
                        },
                    )
    } else {
                    ListItem(
                        headlineContent = { Text(tr("Play with web player")) },
                        supportingContent = { Text(tr("Use YouTube's own player for this video from now on")) },
                        leadingContent = { Icon(Icons.Outlined.Language, null) },
                        colors = itemColors,
                        modifier = Modifier.clickable {
                            controller.fallbackToWeb(reason = tr("Chosen manually"), remember = true)
                            onDismiss()
                        },
                    )
    }
                }
                Page.Quality -> state.qualities.forEach { option ->
                    Choice(option.label, option == state.selectedQuality) {
                        controller.selectQuality(option)
                        onDismiss()
                    }
                }
                Page.Speed -> SPEEDS.forEach { speed ->
                    Choice(speedLabel(speed), speed == state.speed) {
                        controller.setSpeed(speed)
                        onDismiss()
                    }
                }
                Page.SecondCaptions -> {
                    Text(
                        tr("Shown at the top of the picture, with the normal captions at the bottom. Translations are YouTube's own."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Choice(tr("Off"), state.secondCaption == null) {
                        controller.selectSecondCaption(null)
                        onDismiss()
                    }
                    state.secondCaptionOptions().forEach { option ->
                        Choice(option.label, option == state.secondCaption) {
                            controller.selectSecondCaption(option)
                            onDismiss()
                        }
                    }
                }
                Page.Captions -> {
                    Choice(tr("Off"), state.selectedCaption == null) {
                        controller.selectCaption(null)
                        onDismiss()
                    }
                    state.captions.forEach { caption ->
                        Choice(caption.label, caption == state.selectedCaption) {
                            controller.selectCaption(caption)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = {
            if (selected) Icon(Icons.Outlined.Check, null) else Icon(Icons.Outlined.Check, null, tint = Color.Transparent)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
