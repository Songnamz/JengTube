package xyz.jeng.jengtube.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import xyz.jeng.jengtube.extractor.DownloaderImpl
import java.io.File

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val notes: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    /** Handed to Android's installer; the app restarts when it finishes. */
    data class Installing(val info: UpdateInfo) : UpdateState
    /** "Install unknown apps" must be allowed for JengTube first. */
    data class NeedsPermission(val info: UpdateInfo) : UpdateState
    data class Failed(val message: String, val info: UpdateInfo?) : UpdateState
}

/**
 * Updates from this repo's GitHub Releases: every CI build publishes `build-<run number>`,
 * and the run number is also the APK's versionCode. Downloads the APK and installs it with
 * PackageInstaller (same signing key, so it replaces this app and keeps all data).
 */
class Updater(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The update dialog was closed with "Later" for this version (until the app restarts). */
    var dismissedVersion by androidx.compose.runtime.mutableIntStateOf(-1)
        private set

    private var job: Job? = null

    val currentVersionCode: Int
        get() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()

    fun check(silent: Boolean = false) {
        if (job?.isActive == true) return
        job = scope.launch {
            if (!silent) _state.value = UpdateState.Checking
            try {
                val info = withContext(Dispatchers.IO) { fetchLatest() }
                _state.value = if (info != null && info.versionCode > currentVersionCode) {
                    if (!silent) dismissedVersion = -1 // asked by hand: show it even if "Later" was tapped
                    UpdateState.Available(info)
                } else {
                    if (silent) UpdateState.Idle else UpdateState.UpToDate
                }
            } catch (e: Exception) {
                _state.value = if (silent) UpdateState.Idle else UpdateState.Failed(e.message ?: e.javaClass.simpleName, null)
            }
        }
    }

    fun dismiss() {
        when (val s = _state.value) {
            is UpdateState.Available -> dismissedVersion = s.info.versionCode
            is UpdateState.Downloading -> return // keep going in the background
            else -> _state.value = UpdateState.Idle
        }
    }

    fun download(info: UpdateInfo) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(info)
            return
        }
        job?.cancel()
        job = scope.launch {
            _state.value = UpdateState.Downloading(info, 0f)
            try {
                val apk = withContext(Dispatchers.IO) { downloadApk(info) }
                _state.value = UpdateState.Installing(info)
                withContext(Dispatchers.IO) { install(apk) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(e.message ?: e.javaClass.simpleName, info)
            }
        }
    }

    /** Opens Android's "Install unknown apps" page for JengTube. */
    fun openInstallPermissionSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Called from MainActivity.onResume: continue after the user allowed installs. */
    fun onReturnedToApp() {
        val s = _state.value
        if (s is UpdateState.NeedsPermission && context.packageManager.canRequestPackageInstalls()) download(s.info)
    }

    internal fun onInstallFailed(message: String) {
        val info = (_state.value as? UpdateState.Installing)?.info
        _state.value = UpdateState.Failed(message, info)
    }

    private fun fetchLatest(): UpdateInfo? {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        DownloaderImpl.getInstance().client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("GitHub answered ${response.code}")
            val json = JSONObject(response.body.string())
            val tag = json.optString("tag_name")
            val versionCode = tag.removePrefix("build-").toIntOrNull() ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (name.endsWith(".apk")) {
                    return UpdateInfo(
                        versionCode = versionCode,
                        versionName = json.optString("name").removePrefix("JengTube ").ifBlank { tag },
                        apkUrl = asset.getString("browser_download_url"),
                        sizeBytes = asset.optLong("size", -1),
                        notes = json.optString("body").lineSequence()
                            .filterNot { it.startsWith("Install:") || it.startsWith("Built from") }
                            .joinToString("\n").trim(),
                    )
                }
            }
            return null
        }
    }

    private suspend fun downloadApk(info: UpdateInfo): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "JengTube-${info.versionCode}.apk")
        val request = Request.Builder().url(info.apkUrl).build()
        DownloaderImpl.getInstance().client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Download failed (${response.code})")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReported = 0f
                    while (true) {
                        if (!scope.isActive) throw kotlinx.coroutines.CancellationException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val p = done.toFloat() / total
                            if (p - lastReported >= 0.01f) {
                                lastReported = p
                                _state.value = UpdateState.Downloading(info, p)
                            }
                        }
                    }
                }
            }
        }
        return file
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) {
                // After the first in-app update JengTube is its own installer, so later ones may skip the prompt.
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callback = Intent(context, UpdateInstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val pending = PendingIntent.getBroadcast(context, sessionId, callback, flags)
            session.commit(pending.intentSender)
        }
    }

    companion object {
        const val REPO = "Songnamz/JengTube"
    }
}
