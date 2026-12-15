package xyz.jeng.jengtube.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.data.db.ErrorLogDao
import xyz.jeng.jengtube.data.db.ErrorLogEntry

/** A stall's log is saved this long after it's noticed, so it also shows what happened next. */
private const val STALL_SAVE_DELAY_MS = 20_000L

/**
 * An always-on rolling log of playback events (the last 300), written to the Error log (and so to
 * error reports) only when playback really went wrong. Also tracks where the app's window is, so a
 * report says whether a stall happened in PiP, in the background or on screen.
 */
class PlaybackDiagnostics(
    private val scope: CoroutineScope,
    private val errorLog: ErrorLogDao,
    /** Playing again (or closed): a stall that fixed itself isn't worth a report (#33). */
    private val recovered: () -> Boolean,
    private val currentUrl: () -> String?,
) {
    private val log = mutableListOf<String>()
    private val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)

    /** Playback really stopped since the last save: only then is the log worth a report. */
    private var problem = false
    private var saveJob: Job? = null

    var inPip = false
        private set
    var inBackground = false
        private set

    fun add(message: String) {
        log += time.format(java.util.Date()) + "  " + message
        while (log.size > 300) log.removeAt(0)
    }

    /** Something went wrong: the next [save] writes the log. */
    fun markProblem() {
        problem = true
    }

    /**
     * Saves the log, but only when playback really stalled since the last save. A normal
     * minimize/PiP/call just keeps rolling: those logs used to be saved every time and showed up as
     * errors even though everything played fine. Nor is a short wait after which the video plays.
     */
    fun save(stage: String, message: String) {
        if (log.isEmpty() || !problem) return
        problem = false
        if (recovered()) return
        val text = log.joinToString("\n")
        log.clear()
        val url = currentUrl()
        scope.launch {
            errorLog.insert(
                ErrorLogEntry(time = System.currentTimeMillis(), videoUrl = url, stage = stage, message = message, stackTrace = text)
            )
        }
    }

    /** Saves a little later, once what follows has been recorded too (one save pending at a time). */
    fun saveSoon(stage: String, message: () -> String) {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch {
            delay(STALL_SAVE_DELAY_MS)
            save(stage, message())
        }
    }

    /** Logs a window change and remembers PiP / background for [where]. */
    fun onWindowChanged(reason: String) {
        if (reason.isEmpty()) return
        add("window: $reason")
        when (reason) {
            "entered PiP" -> inPip = true
            "left PiP" -> inPip = false
            "app went to background" -> inBackground = true
            "app came to foreground" -> inBackground = false
        }
    }

    /** E.g. "in PiP, web player" or "on screen, mini player, native player". */
    fun where(state: PlaybackUiState): String {
        val window = when {
            inPip -> "in PiP"
            inBackground -> "in the background"
            else -> "on screen, " + if (state.expanded) "full player" else "mini player"
        }
        return window + ", " + if (state.isWeb) "web player" else "native player"
    }
}
