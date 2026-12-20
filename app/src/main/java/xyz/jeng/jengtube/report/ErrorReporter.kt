package xyz.jeng.jengtube.report

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import xyz.jeng.jengtube.BuildConfig
import xyz.jeng.jengtube.data.db.ErrorLogDao
import xyz.jeng.jengtube.data.db.ErrorLogEntry
import xyz.jeng.jengtube.data.settings.SettingsRepository
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Sends new Error log entries (and crashes) to the developer, when "Send error reports" is on.
 *
 * Reports go to a Cloudflare Worker on jengtube.songnam.xyz, which files them as GitHub issues
 * (the GitHub token lives only in the Worker, never in the app). Nothing about the user's
 * Google account is sent: only the error, the video link, the app version and the phone model,
 * plus a random install ID so repeats from the same phone can be told apart.
 */
class ErrorReporter(
    private val context: Context,
    private val dao: ErrorLogDao,
    private val settings: SettingsRepository,
    private val client: () -> OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("error_reports", Context.MODE_PRIVATE)

    private val installId: String
        get() = prefs.getString("install_id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("install_id", it).apply()
        }

    fun start() {
        scope.launch {
            importCrash()
            runCatching { dao.trim() }
            if (prefs.getInt("version", 0) != BuildConfig.VERSION_CODE) {
                // First run of this version: what's in the log happened in an older one and may be
                // fixed already. It used to be sent as if this version had done it (#34-#38).
                prefs.edit()
                    .putInt("version", BuildConfig.VERSION_CODE)
                    .putLong("last_sent", System.currentTimeMillis())
                    .apply()
            }
            val enabled = settings.settings.map { it.sendErrorReports }.distinctUntilChanged()
            combine(dao.all(), enabled) { entries, on -> entries to on }.collectLatest { (entries, on) ->
                if (on) sendNew(entries)
            }
        }
    }

    /** A crash from the last run, written by [recordCrash], goes into the Error log. */
    private suspend fun importCrash() {
        val file = crashFile(context)
        if (!file.exists()) return
        val text = runCatching { file.readText() }.getOrNull()
        file.delete()
        if (text.isNullOrBlank()) return
        val time = text.substringBefore('\n').toLongOrNull() ?: System.currentTimeMillis()
        val trace = text.substringAfter('\n')
        dao.insert(
            ErrorLogEntry(
                time = time,
                videoUrl = null,
                stage = "crash",
                message = trace.lineSequence().firstOrNull().orEmpty().take(300),
                stackTrace = trace,
            )
        )
    }

    private suspend fun sendNew(entries: List<ErrorLogEntry>) {
        val lastSent = prefs.getLong("last_sent", 0)
        val pending = entries.filter { it.time > lastSent }.sortedBy { it.time }
        for (entry in pending) {
            if (!worthReporting(entry)) {
                prefs.edit().putLong("last_sent", entry.time).apply()
                continue
            }
            if (!underDailyLimit()) return
            val ok = withContext(Dispatchers.IO) { runCatching { post(entry) }.getOrDefault(false) }
            if (!ok) return // offline or server error: try again with the next change or next start
            prefs.edit().putLong("last_sent", entry.time).apply()
        }
    }

    /**
     * Errors the app can't do anything about stay in the Error log on the phone but aren't sent:
     * no internet (#15, #16, #19, #27, #28, #29), a slow connection (#31) and YouTube's "confirm you're not a bot" check, which the web
     * player already works around (#18), videos YouTube doesn't offer here (#40), and videos that need
     * the right account: members only, age check, private (#50, #52, #53).
     */
    private fun worthReporting(entry: ErrorLogEntry): Boolean {
        val text = entry.message + "\n" + entry.stackTrace
        return NOT_WORTH_REPORTING.none { text.contains(it) }
    }

    /** At most [DAILY_LIMIT] reports a day from one phone, so a looping error can't flood the inbox. */
    private fun underDailyLimit(): Boolean {
        val today = LocalDate.now().toString()
        val count = if (prefs.getString("day", null) == today) prefs.getInt("day_count", 0) else 0
        if (count >= DAILY_LIMIT) return false
        prefs.edit().putString("day", today).putInt("day_count", count + 1).apply()
        return true
    }

    private fun post(entry: ErrorLogEntry): Boolean {
        val body = JSONObject()
            .put("installId", installId)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("versionCode", BuildConfig.VERSION_CODE)
            .put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("language", xyz.jeng.jengtube.i18n.I18n.speechTag ?: java.util.Locale.getDefault().toLanguageTag())
            .put("time", Instant.ofEpochMilli(entry.time).toString())
            .put("stage", entry.stage.take(100))
            .put("message", redact(entry.message).take(2_000))
            .put("stackTrace", redact(entry.stackTrace).take(30_000))
            .put("videoUrl", entry.videoUrl?.let(::redact))
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("X-JengTube-Report", "1")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client().newCall(request).execute().use { response ->
            if (!response.isSuccessful) Log.w(TAG, "report rejected: ${response.code}")
            // 400/413: the server will never take this one, so don't retry it forever. Anything else
            // (Worker not set up yet, rate limit, GitHub down) is kept and sent later.
            return response.isSuccessful || response.code == 400 || response.code == 413
        }
    }

    companion object {
        private const val TAG = "ErrorReporter"
        private const val ENDPOINT = "https://jengtube.songnam.xyz/api/report"
        private const val DAILY_LIMIT = 30
        private val NOT_WORTH_REPORTING = listOf(
            "java.net.UnknownHostException",
            "java.net.SocketTimeoutException",
            "java.net.ConnectException",
            "SignInConfirmNotBotException",
            "UNPLAYABLE: \"This video is not available\"",
            // Videos that need an account allowed to watch them (#50, #52, #53): see restrictedVideoReason.
            "PaidContentException",
            "YoutubeMusicPremiumContentException",
            "AgeRestrictedContentException",
            "Sign in to confirm your age",
            "PrivateContentException",
            "GeographicRestrictionException",
            "AccountTerminatedException",
        )

        private fun crashFile(context: Context) = File(context.filesDir, "last_crash.txt")

        /** Call from the uncaught-exception handler: saves the crash for the next start. */
        fun recordCrash(context: Context, error: Throwable) {
            runCatching {
                crashFile(context).writeText("${System.currentTimeMillis()}\n${error.stackTraceToString()}")
            }
        }

        // Stream URLs carry the phone's IP address and signatures: keep only the parameter names.
        private val secretParams = Regex("""([?&](?:ip|ipbits|sig|lsig|signature|n|pot|ei|cpn|mn|mv|ms|pl|sparams|key|access_token|token)=)[^&\s"']+""")
        private val emails = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
        private val bearer = Regex("""(?i)(bearer\s+)[\w.\-]+""")

        fun redact(text: String): String = text
            .replace(secretParams, "$1…")
            .replace(emails, "<email>")
            .replace(bearer, "$1…")
    }
}
