@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.BuildConfig
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.data.settings.AppSettings
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.ui.components.MessageBox
import java.text.DateFormat
import java.util.Date

@Composable
private fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
        actions = { actions() },
    )
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onErrorLog: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()
    var qualityDialog by remember { mutableStateOf(false) }
    var sponsorDialog by remember { mutableStateOf(false) }
    val fallbackCountFlow = remember { container.fallbackVideos.count() }
    val fallbackCount by fallbackCountFlow.collectAsStateWithLifecycle(initialValue = 0)

    Scaffold(topBar = { BackTopBar("Settings", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionTitle("Playback")
            ListItem(
                headlineContent = { Text("Default quality") },
                supportingContent = { Text(settings.defaultQuality) },
                modifier = Modifier.clickable { qualityDialog = true },
            )
            SwitchItem("Background play", "Keep playing with the screen off or in another app", settings.backgroundPlay) {
                scope.launch { container.settings.setBackgroundPlay(it) }
            }
            SwitchItem("Autoplay", "Play the next video from \"Up next\" when one finishes", settings.autoplay) {
                scope.launch { container.settings.setAutoplay(it) }
            }
            SwitchItem("Picture-in-picture", "Shrink the video to a floating window when you press Home", settings.autoPip) {
                scope.launch { container.settings.setAutoPip(it) }
            }

            HorizontalDivider()
            SectionTitle("SponsorBlock")
            SwitchItem("Skip sponsors", "Skip parts other viewers marked on SponsorBlock", settings.sponsorBlock) {
                scope.launch { container.settings.setSponsorBlock(it) }
            }
            ListItem(
                headlineContent = { Text("What to skip") },
                supportingContent = {
                    val names = xyz.jeng.jengtube.sponsor.SponsorBlock.CATEGORIES.filter { it.key in settings.sponsorSkip }.map { it.label }
                    Text(if (names.isEmpty()) "Nothing (only marked on the seek bar)" else names.joinToString(", "))
                },
                modifier = Modifier.clickable(enabled = settings.sponsorBlock) { sponsorDialog = true },
            )

            HorizontalDivider()
            SectionTitle("Data")
            ListItem(
                headlineContent = { Text("Clear search history") },
                modifier = Modifier.clickable {
                    scope.launch { container.searchHistory.clear() }
                    Toast.makeText(context, "Search history cleared", Toast.LENGTH_SHORT).show()
                },
            )
            ListItem(
                headlineContent = { Text("Clear web-player list") },
                supportingContent = {
                    Text(
                        if (fallbackCount == 0) "No videos use the web player"
                        else "$fallbackCount video(s) always open in the web player"
                    )
                },
                modifier = Modifier.clickable {
                    scope.launch { container.fallbackVideos.clear() }
                    Toast.makeText(context, "Web-player list cleared", Toast.LENGTH_SHORT).show()
                },
            )
            ListItem(
                headlineContent = { Text("Clear watch history") },
                supportingContent = { Text("Also forgets resume positions") },
                modifier = Modifier.clickable {
                    scope.launch { container.watchHistory.clear() }
                    Toast.makeText(context, "Watch history cleared", Toast.LENGTH_SHORT).show()
                },
            )

            HorizontalDivider()
            SectionTitle("Account")
            val account by container.account.state.collectAsStateWithLifecycle()
            when (val a = account) {
                is xyz.jeng.jengtube.account.AccountState.SignedIn -> {
                    ListItem(
                        headlineContent = { Text(a.profile?.name ?: "Signed in with Google") },
                        supportingContent = { Text("Subscriptions, likes and playlists are on") },
                        leadingContent = { xyz.jeng.jengtube.ui.components.Avatar(a.profile?.avatarUrl, size = 40, name = a.profile?.name) },
                    )
                    ListItem(
                        headlineContent = { Text("Sign out") },
                        modifier = Modifier.clickable { container.account.signOut() },
                    )
                }
                xyz.jeng.jengtube.account.AccountState.Working -> ListItem(headlineContent = { Text("Signing in…") })
                else -> ListItem(
                    headlineContent = { Text("Sign in with Google") },
                    supportingContent = { Text("For your subscriptions, liking videos and saving to playlists") },
                    modifier = Modifier.clickable { container.account.signIn() },
                )
            }
            xyz.jeng.jengtube.ui.account.AccountErrorDialog()

            HorizontalDivider()
            SectionTitle("Troubleshooting")
            ListItem(
                headlineContent = { Text("Error log") },
                supportingContent = { Text("Playback and extraction errors you can copy") },
                modifier = Modifier.clickable(onClick = onErrorLog),
            )
            val updateState by container.updater.state.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text("Check for updates") },
                supportingContent = {
                    Text(
                        if (updateState is xyz.jeng.jengtube.update.UpdateState.Checking) "Checking…"
                        else "Installed: ${BuildConfig.VERSION_NAME}. Updates come from GitHub Releases."
                    )
                },
                modifier = Modifier.clickable { container.updater.check() },
            )
        }
    }

    if (sponsorDialog) {
        AlertDialog(
            onDismissRequest = { sponsorDialog = false },
            confirmButton = { TextButton(onClick = { sponsorDialog = false }) { Text("Done") } },
            title = { Text("Skip automatically") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    xyz.jeng.jengtube.sponsor.SponsorBlock.CATEGORIES.forEach { category ->
                        val checked = category.key in settings.sponsorSkip
                        ListItem(
                            headlineContent = { Text(category.label) },
                            leadingContent = {
                                androidx.compose.foundation.layout.Box(
                                    Modifier
                                        .padding(top = 2.dp)
                                        .size(12.dp)
                                        .background(androidx.compose.ui.graphics.Color(category.color), androidx.compose.foundation.shape.CircleShape),
                                )
                            },
                            trailingContent = { androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null) },
                            modifier = Modifier.clickable {
                                val next = if (checked) settings.sponsorSkip - category.key else settings.sponsorSkip + category.key
                                scope.launch { container.settings.setSponsorSkip(next) }
                            },
                        )
                    }
                    Text(
                        "Parts you don't skip still show on the seek bar, with a Skip button while they play.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
        )
    }

    if (qualityDialog) {
        AlertDialog(
            onDismissRequest = { qualityDialog = false },
            confirmButton = { TextButton(onClick = { qualityDialog = false }) { Text("Close") } },
            title = { Text("Default quality") },
            text = {
                Column {
                    SettingsRepository.QUALITY_OPTIONS.reversed().forEach { option ->
                        ListItem(
                            headlineContent = { Text(option) },
                            leadingContent = { RadioButton(selected = option == settings.defaultQuality, onClick = null) },
                            modifier = Modifier.clickable {
                                scope.launch { container.settings.setDefaultQuality(option) }
                                qualityDialog = false
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchItem(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

private fun ErrorLogEntry.asText(): String = buildString {
    appendLine("Time: ${DateFormat.getDateTimeInstance().format(Date(time))}")
    appendLine("Stage: $stage")
    videoUrl?.let { appendLine("Video: $it") }
    appendLine("App: JengTube ${BuildConfig.VERSION_NAME}")
    appendLine("Message: $message")
    appendLine()
    append(stackTrace)
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("JengTube error", text))
    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

@Composable
fun ErrorLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val entriesFlow = remember { container.errorLog.all() }
    val entries by entriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            BackTopBar("Error log", onBack) {
                if (entries.isNotEmpty()) {
                    IconButton(onClick = { copy(context, entries.joinToString("\n\n-----\n\n") { it.asText() }) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy all")
                    }
                    IconButton(onClick = { scope.launch { container.errorLog.clear() } }) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear")
                    }
                }
            }
        },
    ) { padding ->
        if (entries.isEmpty()) {
            MessageBox("No errors logged", "If a video fails to play, the details show up here.", modifier = Modifier.fillMaxSize().padding(padding))
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(12.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickable { copy(context, entry.asText()) },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                "${entry.stage} · ${DateFormat.getDateTimeInstance().format(Date(entry.time))}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            entry.videoUrl?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                entry.message,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(top = 6.dp),
                                maxLines = 8,
                            )
                            Text(
                                "Tap to copy full details",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp).align(Alignment.End),
                            )
                        }
                    }
                }
            }
        }
    }
}
