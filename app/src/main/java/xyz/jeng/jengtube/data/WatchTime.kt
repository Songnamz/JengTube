package xyz.jeng.jengtube.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import xyz.jeng.jengtube.i18n.tr
import java.time.LocalDate

/**
 * How long you really watch: seconds of playback per day, and per channel, for the last 90 days.
 * Only time a video is actually playing counts (not paused, not loading). Kept on the phone.
 * An optional daily limit sends one reminder the day you go over it.
 */
class WatchTime(private val context: Context) {
    data class Day(val seconds: Long, val channels: Map<String, Long>)

    private val prefs = context.getSharedPreferences("watch_time", Context.MODE_PRIVATE)
    private val days = HashMap<String, Day>()
    private var unsaved = 0

    /** Daily limit in minutes (0 = off). */
    private val _limitMinutes = MutableStateFlow(prefs.getInt(KEY_LIMIT, 0))
    val limitMinutes: StateFlow<Int> = _limitMinutes.asStateFlow()

    /** Seconds watched today, updated as you watch. */
    private val _today = MutableStateFlow(0L)
    val today: StateFlow<Long> = _today.asStateFlow()

    init {
        synchronized(days) {
            prefs.getString(KEY_DAYS, null)?.let { runCatching { days.putAll(fromJson(it)) } }
            _today.value = days[todayKey()]?.seconds ?: 0
        }
    }

    /** Called once a second while a video plays. */
    fun addSecond(channelName: String) {
        val key = todayKey()
        val total = synchronized(days) {
            val day = days[key] ?: Day(0, emptyMap())
            val name = channelName.ifBlank { "?" }
            val channels = day.channels + (name to ((day.channels[name] ?: 0) + 1))
            days[key] = Day(day.seconds + 1, channels)
            day.seconds + 1
        }
        _today.value = total
        if (++unsaved >= 30) save()
        val limit = _limitMinutes.value
        if (limit > 0 && total == limit * 60L && prefs.getString(KEY_REMINDED, null) != key) {
            prefs.edit().putString(KEY_REMINDED, key).apply()
            remind(limit)
        }
    }

    fun setLimitMinutes(minutes: Int) {
        _limitMinutes.value = minutes
        prefs.edit().putInt(KEY_LIMIT, minutes).apply()
    }

    /** The last [count] days, oldest first (today last), with days you didn't watch as 0. */
    fun lastDays(count: Int): List<Pair<LocalDate, Day>> {
        val today = LocalDate.now()
        return synchronized(days) {
            (count - 1 downTo 0).map { back ->
                val date = today.minusDays(back.toLong())
                date to (days[date.toString()] ?: Day(0, emptyMap()))
            }
        }
    }

    /** Channels by time watched over the last [count] days, most first. */
    fun topChannels(count: Int): List<Pair<String, Long>> {
        val totals = HashMap<String, Long>()
        lastDays(count).forEach { (_, day) -> day.channels.forEach { (name, s) -> totals[name] = (totals[name] ?: 0) + s } }
        return totals.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun clear() {
        synchronized(days) { days.clear() }
        _today.value = 0
        save()
    }

    fun save() {
        unsaved = 0
        val cutoff = LocalDate.now().minusDays(KEEP_DAYS).toString()
        val json = synchronized(days) {
            days.keys.filter { it < cutoff }.forEach { days.remove(it) }
            toJson(days)
        }
        prefs.edit().putString(KEY_DAYS, json).apply()
    }

    fun exportJson(): String = synchronized(days) { toJson(days) }

    /** Adds a backup's days: for a day in both, the larger count is kept. */
    fun importJson(json: String) {
        val incoming = fromJson(json)
        synchronized(days) {
            incoming.forEach { (key, day) ->
                val mine = days[key]
                if (mine == null || day.seconds > mine.seconds) days[key] = day
            }
            _today.value = days[todayKey()]?.seconds ?: 0
        }
        save()
    }

    private fun remind(limit: Int) {
        val text = tr("You've watched %s today, your daily limit.", Format.watchTime(limit * 60L))
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Watch time"), NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(tr("Time for a break?"))
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    private fun todayKey() = LocalDate.now().toString()

    private fun toJson(map: Map<String, Day>): String = JSONObject().apply {
        map.forEach { (key, day) ->
            put(key, JSONObject().put("s", day.seconds).put("c", JSONObject().apply { day.channels.forEach { (n, s) -> put(n, s) } }))
        }
    }.toString()

    private fun fromJson(json: String): Map<String, Day> {
        val o = JSONObject(json)
        val result = HashMap<String, Day>()
        o.keys().forEach { key ->
            val d = o.optJSONObject(key) ?: return@forEach
            val c = d.optJSONObject("c")
            val channels = HashMap<String, Long>()
            c?.keys()?.forEach { name -> channels[name] = c.optLong(name) }
            result[key] = Day(d.optLong("s"), channels)
        }
        return result
    }

    private companion object {
        const val KEY_DAYS = "days"
        const val KEY_LIMIT = "limit_minutes"
        const val KEY_REMINDED = "reminded_on"
        const val KEEP_DAYS = 90L
        const val CHANNEL = "watch_time"
        const val NOTIFICATION_ID = 4201
    }
}
