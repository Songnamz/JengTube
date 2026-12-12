package xyz.jeng.jengtube.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shows the update flow whenever there is something to say (new version, progress, problem). */
@Composable
fun UpdateDialog(updater: Updater) {
    val state by updater.state.collectAsState()
    when (val s = state) {
        is UpdateState.Available -> if (s.info.versionCode != updater.dismissedVersion) {
            AlertDialog(
                onDismissRequest = updater::dismiss,
                title = { Text("Update available") },
                text = {
                    Column {
                        Text("JengTube ${s.info.versionName} is ready." + sizeText(s.info.sizeBytes))
                        if (s.info.notes.isNotBlank()) {
                            Text(
                                s.info.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 12.dp).heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { updater.download(s.info) }) { Text("Update") } },
                dismissButton = { TextButton(onClick = updater::dismiss) { Text("Later") } },
            )
        }
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading update") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${(s.progress * 100).toInt()}%", modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {},
        )
        is UpdateState.Installing -> AlertDialog(
            onDismissRequest = updater::dismiss,
            title = { Text("Installing") },
            text = { Text("Confirm on the next screen if Android asks. JengTube restarts when it's done.") },
            confirmButton = { TextButton(onClick = updater::dismiss) { Text("OK") } },
        )
        is UpdateState.NeedsPermission -> AlertDialog(
            onDismissRequest = updater::dismiss,
            title = { Text("One-time permission") },
            text = { Text("To install updates itself, JengTube needs \"Install unknown apps\". Turn it on, then come back; the update continues.") },
            confirmButton = { TextButton(onClick = updater::openInstallPermissionSettings) { Text("Open settings") } },
            dismissButton = { TextButton(onClick = updater::dismiss) { Text("Cancel") } },
        )
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = updater::dismiss,
            title = { Text("Update failed") },
            text = { Text(s.message) },
            confirmButton = {
                if (s.info != null) {
                    TextButton(onClick = { updater.download(s.info) }) { Text("Try again") }
                } else {
                    TextButton(onClick = { updater.check() }) { Text("Try again") }
                }
            },
            dismissButton = { TextButton(onClick = updater::dismiss) { Text("Close") } },
        )
        UpdateState.UpToDate -> AlertDialog(
            onDismissRequest = updater::dismiss,
            title = { Text("Up to date") },
            text = { Text("You have the latest JengTube.") },
            confirmButton = { TextButton(onClick = updater::dismiss) { Text("OK") } },
        )
        UpdateState.Idle, UpdateState.Checking -> Unit
    }
}

private fun sizeText(bytes: Long): String =
    if (bytes > 0) " (%.1f MB)".format(bytes / 1_048_576.0) else ""
