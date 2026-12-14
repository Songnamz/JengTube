@file:OptIn(ExperimentalMaterial3Api::class)

package xyz.jeng.jengtube.ui.settings

import xyz.jeng.jengtube.i18n.tr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Back")) }
        },
        actions = { actions() },
    )
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onErrorLog: () -> Unit, onHidden: () -> Unit = {}) {
    val context = LocalContext.current
    val container = context.appContainer
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()
    var qualityDialog by remember { mutableStateOf(false) }
    var sponsorDialog by remember { mutableStateOf(false) }
    var languageDialog by remember { mutableStateOf(false) }
    val fallbackCountFlow = remember { container.fallbackVideos.count() }
    val fallbackCount by fallbackCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    var backupBusy by remember { mutableStateOf(false) }
    var restartFor by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            val message = try {
                val c = container.backup.export(uri)
                tr("Backed up %d watched video(s), %d search(es) and %d hidden item(s)", c.watched, c.searches, c.hidden)
            } catch (e: Exception) {
                tr("Backup failed: %s", e.message ?: e.javaClass.simpleName)
            }
            backupBusy = false
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            val message = try {
                val r = container.backup.restore(uri)
                restartFor = r.language
                tr("Restored: %d new watched video(s), %d new search(es), %d new hidden item(s)", r.counts.watched, r.counts.searches, r.counts.hidden)
            } catch (e: xyz.jeng.jengtube.data.Backup.NotABackup) {
                tr("This file isn't a JengTube backup")
            } catch (e: Exception) {
                tr("Restore failed: %s", e.message ?: e.javaClass.simpleName)
            }
            backupBusy = false
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(topBar = { BackTopBar(tr("Settings"), onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionTitle(tr("Language"))
            ListItem(
                headlineContent = { Text("ภาษา / Language") },
                supportingContent = { Text(languageName(xyz.jeng.jengtube.i18n.I18n.choice)) },
                modifier = Modifier.clickable { languageDialog = true },
            )

            HorizontalDivider()
            SectionTitle(tr("Playback"))
            ListItem(
                headlineContent = { Text(tr("Default quality")) },
                supportingContent = { Text(settings.defaultQuality) },
                modifier = Modifier.clickable { qualityDialog = true },
            )
            SwitchItem(tr("Background play"), tr("Keep playing with the screen off or in another app"), settings.backgroundPlay) {
                scope.launch { container.settings.setBackgroundPlay(it) }
            }
            SwitchItem(tr("Autoplay"), tr("Play the next video from \"Up next\" when one finishes"), settings.autoplay) {
                scope.launch { container.settings.setAutoplay(it) }
            }
            SwitchItem(tr("Picture-in-picture"), tr("Shrink the video to a floating window when you press Home"), settings.autoPip) {
                scope.launch { container.settings.setAutoPip(it) }
            }

            HorizontalDivider()
            SectionTitle("SponsorBlock")
            SwitchItem(tr("Skip sponsors"), tr("Skip parts other viewers marked on SponsorBlock"), settings.sponsorBlock) {
                scope.launch { container.settings.setSponsorBlock(it) }
            }
            ListItem(
                headlineContent = { Text(tr("What to skip")) },
                supportingContent = {
                    val names = xyz.jeng.jengtube.sponsor.SponsorBlock.CATEGORIES.filter { it.key in settings.sponsorSkip }.map { tr(it.label) }
                    Text(if (names.isEmpty()) tr("Nothing (only marked on the seek bar)") else names.joinToString(", "))
                },
                modifier = Modifier.clickable(enabled = settings.sponsorBlock) { sponsorDialog = true },
            )

            HorizontalDivider()
            SectionTitle(tr("Data"))
            ListItem(
                headlineContent = { Text(tr("Back up to a file")) },
                supportingContent = { Text(tr("Settings, history, searches, blocked and hidden items, channel groups and watch time")) },
                modifier = Modifier.clickable(enabled = !backupBusy) { exportLauncher.launch(xyz.jeng.jengtube.data.Backup.fileName()) },
            )
            ListItem(
                headlineContent = { Text(tr("Restore from a file")) },
                supportingContent = { Text(tr("Adds a backup to what's on this phone. Nothing is deleted.")) },
                modifier = Modifier.clickable(enabled = !backupBusy) {
                    importLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                },
            )
            ListItem(
                headlineContent = { Text(tr("Clear search history")) },
                modifier = Modifier.clickable {
                    scope.launch { container.searchHistory.clear() }
                    Toast.makeText(context, tr("Search history cleared"), Toast.LENGTH_SHORT).show()
                },
            )
            ListItem(
                headlineContent = { Text(tr("Clear web-player list")) },
                supportingContent = {
                    Text(
                        if (fallbackCount == 0) tr("No videos use the web player")
                        else tr("%d video(s) always open in the web player", fallbackCount)
                    )
                },
                modifier = Modifier.clickable {
                    scope.launch { container.fallbackVideos.clear() }
                    Toast.makeText(context, tr("Web-player list cleared"), Toast.LENGTH_SHORT).show()
                },
            )
            val hidden by container.feedFilter.hidden.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text(tr("Blocked and hidden")) },
                supportingContent = {
                    Text(
                        if (hidden.isEmpty) tr("Nothing blocked or hidden")
                        else tr(
                            "%d blocked channel(s), %d channel(s) not recommended, %d video(s) not interested, %d hidden word(s)",
                            hidden.blocked.size, hidden.notRecommended.size, hidden.videos.size, hidden.keywords.size,
                        )
                    )
                },
                modifier = Modifier.clickable(onClick = onHidden),
            )
            ListItem(
                headlineContent = { Text(tr("Clear watch history")) },
                supportingContent = { Text(tr("Also forgets resume positions")) },
                modifier = Modifier.clickable {
                    scope.launch { container.watchHistory.clear() }
                    Toast.makeText(context, tr("Watch history cleared"), Toast.LENGTH_SHORT).show()
                },
            )

            HorizontalDivider()
            SectionTitle(tr("Account"))
            val account by container.account.state.collectAsStateWithLifecycle()
            when (val a = account) {
                is xyz.jeng.jengtube.account.AccountState.SignedIn -> {
                    ListItem(
                        headlineContent = { Text(a.profile?.name ?: tr("Signed in with Google")) },
                        supportingContent = { Text(tr("Subscriptions, likes and playlists are on")) },
                        leadingContent = { xyz.jeng.jengtube.ui.components.Avatar(a.profile?.avatarUrl, size = 40, name = a.profile?.name) },
                    )
                    ListItem(
                        headlineContent = { Text(tr("Sign out")) },
                        modifier = Modifier.clickable { container.account.signOut() },
                    )
                }
                xyz.jeng.jengtube.account.AccountState.Working -> ListItem(headlineContent = { Text(tr("Signing in…")) })
                else -> ListItem(
                    headlineContent = { Text(tr("Sign in with Google")) },
                    supportingContent = { Text(tr("For your subscriptions, liking videos and saving to playlists")) },
                    modifier = Modifier.clickable { container.account.signIn() },
                )
            }
            xyz.jeng.jengtube.ui.account.AccountErrorDialog()

            HorizontalDivider()
            SectionTitle(tr("Troubleshooting"))
            ListItem(
                headlineContent = { Text(tr("Error log")) },
                supportingContent = { Text(tr("Playback and extraction errors you can copy")) },
                modifier = Modifier.clickable(onClick = onErrorLog),
            )
            SwitchItem(
                tr("Send error reports"),
                tr("Errors and crashes go to the developer so they can be fixed. No account details are sent."),
                settings.sendErrorReports,
            ) { scope.launch { container.settings.setSendErrorReports(it) } }
            val updateState by container.updater.state.collectAsStateWithLifecycle()
            ListItem(
                headlineContent = { Text(tr("Check for updates")) },
                supportingContent = {
                    Text(
                        if (updateState is xyz.jeng.jengtube.update.UpdateState.Checking) tr("Checking…")
                        else tr("Installed: %s. Updates come from GitHub Releases.", BuildConfig.VERSION_NAME)
                    )
                },
                modifier = Modifier.clickable { container.updater.check() },
            )
        }
    }

    restartFor?.let { language ->
        AlertDialog(
            onDismissRequest = { restartFor = null },
            confirmButton = {
                TextButton(onClick = {
                    restartFor = null
                    xyz.jeng.jengtube.i18n.I18n.set(context, language)
                }) { Text(tr("Restart")) }
            },
            dismissButton = { TextButton(onClick = { restartFor = null }) { Text(tr("Not now")) } },
            title = { Text("ภาษา / Language") },
            text = { Text(tr("The backup uses %s. Restart the app to switch to it?", languageName(language))) },
        )
    }

    if (languageDialog) {
        AlertDialog(
            onDismissRequest = { languageDialog = false },
            confirmButton = { TextButton(onClick = { languageDialog = false }) { Text(tr("Close")) } },
            title = { Text("ภาษา / Language") },
            text = {
                Column {
                    listOf(xyz.jeng.jengtube.i18n.I18n.SYSTEM, xyz.jeng.jengtube.i18n.I18n.ENGLISH, xyz.jeng.jengtube.i18n.I18n.THAI).forEach { option ->
                        ListItem(
                            headlineContent = { Text(languageName(option)) },
                            leadingContent = { RadioButton(selected = option == xyz.jeng.jengtube.i18n.I18n.choice, onClick = null) },
                            modifier = Modifier.clickable {
                                languageDialog = false
                                if (option != xyz.jeng.jengtube.i18n.I18n.choice) xyz.jeng.jengtube.i18n.I18n.set(context, option)
                            },
                        )
                    }
                    Text(
                        tr("The app restarts to change the language."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
        )
    }

    if (sponsorDialog) {
        AlertDialog(
            onDismissRequest = { sponsorDialog = false },
            confirmButton = { TextButton(onClick = { sponsorDialog = false }) { Text(tr("Done")) } },
            title = { Text(tr("Skip automatically")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    xyz.jeng.jengtube.sponsor.SponsorBlock.CATEGORIES.forEach { category ->
                        val checked = category.key in settings.sponsorSkip
                        ListItem(
                            headlineContent = { Text(tr(category.label)) },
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
                        tr("Parts you don't skip still show on the seek bar, with a Skip button while they play."),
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
            confirmButton = { TextButton(onClick = { qualityDialog = false }) { Text(tr("Close")) } },
            title = { Text(tr("Default quality")) },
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

private fun languageName(choice: String) = when (choice) {
    xyz.jeng.jengtube.i18n.I18n.THAI -> "ไทย"
    xyz.jeng.jengtube.i18n.I18n.ENGLISH -> "English"
    else -> tr("System default")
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
    Toast.makeText(context, tr("Copied"), Toast.LENGTH_SHORT).show()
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
            BackTopBar(tr("Error log"), onBack) {
                if (entries.isNotEmpty()) {
                    IconButton(onClick = { copy(context, entries.joinToString("\n\n-----\n\n") { it.asText() }) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = tr("Copy all"))
                    }
                    IconButton(onClick = { scope.launch { container.errorLog.clear() } }) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = tr("Clear"))
                    }
                }
            }
        },
    ) { padding ->
        if (entries.isEmpty()) {
            MessageBox(tr("No errors logged"), tr("If a video fails to play, the details show up here."), modifier = Modifier.fillMaxSize().padding(padding))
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
                                tr("Tap to copy full details"),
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

/** Blocked channels, channels you don't want recommended and "Not interested" videos, each one can be taken back. */
@Composable
fun HiddenScreen(onBack: () -> Unit) {
    val filter = LocalContext.current.appContainer.feedFilter
    val hidden by filter.hidden.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BackTopBar(tr("Blocked and hidden"), onBack) {
                if (!hidden.isEmpty) TextButton(onClick = { confirmClear = true }) { Text(tr("Clear all")) }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { SectionTitle(tr("Hidden words")) }
            item {
                Text(
                    tr("Videos with any of these words in the title are hidden everywhere: Home, Search, Subscriptions and Up next. Good for spoilers."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                var word by remember { mutableStateOf("") }
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.OutlinedTextField(
                        value = word,
                        onValueChange = { word = it },
                        placeholder = { Text(tr("Add a word")) },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { filter.addKeyword(word); word = "" }),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { filter.addKeyword(word); word = "" }, enabled = word.isNotBlank()) { Text(tr("Add")) }
                }
            }
            items(hidden.keywords, key = { "k-$it" }) { k ->
                ListItem(
                    headlineContent = { Text(k) },
                    trailingContent = { TextButton(onClick = { filter.removeKeyword(k) }) { Text(tr("Remove")) } },
                )
            }
            if (hidden.videos.isEmpty() && hidden.notRecommended.isEmpty() && hidden.blocked.isEmpty()) {
                item {
                    Text(
                        tr("Use the ⋮ menu on a video to block its channel or mark it Not interested."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (hidden.blocked.isNotEmpty()) {
                item { SectionTitle(tr("Blocked channels")) }
                item {
                    Text(
                        tr("Hidden everywhere: Home, Search, Subscriptions, Up next and autoplay."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                items(hidden.blocked, key = { "b-" + it.key }) { c ->
                    ListItem(
                        leadingContent = { xyz.jeng.jengtube.ui.components.Avatar(c.avatarUrl, size = 40, name = c.name) },
                        headlineContent = { Text(c.name.ifBlank { tr("Unknown channel") }) },
                        trailingContent = { TextButton(onClick = { filter.removeBlocked(c) }) { Text(tr("Unblock")) } },
                    )
                }
            }
            if (hidden.notRecommended.isNotEmpty()) {
                item { SectionTitle(tr("Channels not recommended")) }
                item {
                    Text(
                        tr("Kept out of Home and Up next, but still found in Search."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                items(hidden.notRecommended, key = { "n-" + it.key }) { c ->
                    ListItem(
                        leadingContent = { xyz.jeng.jengtube.ui.components.Avatar(c.avatarUrl, size = 40, name = c.name) },
                        headlineContent = { Text(c.name.ifBlank { tr("Unknown channel") }) },
                        trailingContent = { TextButton(onClick = { filter.removeNotRecommended(c) }) { Text(tr("Remove")) } },
                    )
                }
            }
            if (hidden.videos.isNotEmpty()) {
                item { SectionTitle(tr("Not interested")) }
                items(hidden.videos, key = { "v-" + it.id }) { v ->
                    ListItem(
                        leadingContent = {
                            xyz.jeng.jengtube.ui.components.Thumbnail(
                                v.thumbnailUrl, 0, false, Modifier.size(width = 96.dp, height = 54.dp), corner = 6,
                            )
                        },
                        headlineContent = { Text(v.title.ifBlank { tr("Video %s", v.id) }, maxLines = 2) },
                        supportingContent = { if (v.channelName.isNotBlank()) Text(v.channelName, maxLines = 1) },
                        trailingContent = { TextButton(onClick = { filter.remove(v) }) { Text(tr("Remove")) } },
                    )
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(tr("Clear all?")) },
            text = { Text(tr("Blocked channels and everything marked Not interested can show up again.")) },
            confirmButton = {
                TextButton(onClick = { filter.clear(); confirmClear = false }) { Text(tr("Clear all")) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Cancel")) } },
        )
    }
}
