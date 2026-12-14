package xyz.jeng.jengtube.data

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale

object Format {
    private val thai get() = xyz.jeng.jengtube.i18n.I18n.thai

    /** Thai counts the way YouTube shows them in Thai: พัน, หมื่น, แสน, ล้าน. */
    private fun thaiNumber(value: Long): String = when {
        value < 1_000 -> value.toString()
        value < 10_000 -> trim(value / 1_000.0) + " พัน"
        value < 100_000 -> trim(value / 10_000.0) + " หมื่น"
        value < 1_000_000 -> trim(value / 100_000.0) + " แสน"
        else -> trim(value / 1_000_000.0) + " ล้าน"
    }

    fun compactNumber(value: Long): String = if (value >= 0 && thai) thaiNumber(value) else when {
        value < 0 -> ""
        value < 1_000 -> value.toString()
        value < 1_000_000 -> trim(value / 1_000.0) + "K"
        value < 1_000_000_000 -> trim(value / 1_000_000.0) + "M"
        else -> trim(value / 1_000_000_000.0) + "B"
    }

    private fun trim(v: Double): String =
        if (v >= 10) v.toLong().toString() else String.format(Locale.US, "%.1f", v).removeSuffix(".0")

    fun views(value: Long): String = when {
        value < 0 -> ""
        thai -> "การดู ${compactNumber(value)} ครั้ง"
        else -> "${compactNumber(value)} views"
    }

    fun subscribers(value: Long): String = when {
        value < 0 -> ""
        thai -> "ผู้ติดตาม ${compactNumber(value)} คน"
        else -> "${compactNumber(value)} subscribers"
    }

    fun duration(seconds: Long): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** Time spent watching: "1 h 5 min", "45 min", "under 1 min". */
    fun watchTime(seconds: Long): String {
        val minutes = seconds / 60
        val h = minutes / 60
        val m = minutes % 60
        return when {
            minutes < 1 -> xyz.jeng.jengtube.i18n.tr("under 1 min")
            h == 0L -> xyz.jeng.jengtube.i18n.tr("%d min", m)
            m == 0L -> xyz.jeng.jengtube.i18n.tr("%d h", h)
            else -> xyz.jeng.jengtube.i18n.tr("%d h %d min", h, m)
        }
    }

    fun millis(ms: Long): String = duration(ms.coerceAtLeast(0) / 1000).ifEmpty { "0:00" }

    /** "Channel · 1.2M views · 3 days ago", skipping empty parts. */
    fun metaLine(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

    /**
     * Upload time as YouTube shows it ("3 days ago"). The extractor sometimes hands back a raw
     * timestamp such as "2025-07-22T04:30:27-07:00"; those are turned into a relative time, while
     * text that is already readable ("3 days ago", "Streamed 2 hours ago") is kept as it is.
     */
    fun uploaded(text: String?): String? {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (thai) englishAgoToThai(raw)?.let { return it }
        if (!raw.first().isDigit()) return raw
        val instant = runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(raw) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(raw).atZone(ZoneId.systemDefault()).toInstant() }.getOrNull()
            ?: runCatching { LocalDate.parse(raw.take(10)).atStartOfDay(ZoneId.systemDefault()).toInstant() }.getOrNull()
            ?: return raw
        return ago(instant)
    }

    private val THAI_UNITS = mapOf(
        "second" to "วินาที", "minute" to "นาที", "hour" to "ชั่วโมง", "day" to "วัน",
        "week" to "สัปดาห์", "month" to "เดือน", "year" to "ปี",
    )

    /** "3 days ago" / "Streamed 2 hours ago" (YouTube's English text) in Thai; null if it isn't that. */
    private fun englishAgoToThai(text: String): String? {
        val m = Regex("^(Streamed |Premiered )?(\\d+) (second|minute|hour|day|week|month|year)s? ago$", RegexOption.IGNORE_CASE)
            .find(text) ?: return if (text.equals("just now", true)) "เมื่อสักครู่" else null
        val prefix = when (m.groupValues[1].trim().lowercase()) {
            "streamed" -> "สตรีมเมื่อ "
            "premiered" -> "เปิดตัวเมื่อ "
            else -> ""
        }
        return "$prefix${m.groupValues[2]} ${THAI_UNITS[m.groupValues[3].lowercase()]}ที่แล้ว"
    }

    fun ago(then: Instant): String {
        val seconds = Duration.between(then, Instant.now()).seconds.coerceAtLeast(0)
        fun plural(n: Long, unit: String) =
            if (thai) "$n ${THAI_UNITS[unit]}ที่แล้ว" else "$n $unit${if (n == 1L) "" else "s"} ago"
        return when {
            seconds < 60 -> if (thai) "เมื่อสักครู่" else "just now"
            seconds < 3600 -> plural(seconds / 60, "minute")
            seconds < 86_400 -> plural(seconds / 3600, "hour")
            seconds < 7 * 86_400 -> plural(seconds / 86_400, "day")
            seconds < 30 * 86_400 -> plural(seconds / (7 * 86_400), "week")
            seconds < 365 * 86_400 -> plural(seconds / (30 * 86_400), "month")
            else -> plural(seconds / (365 * 86_400), "year")
        }
    }
}
