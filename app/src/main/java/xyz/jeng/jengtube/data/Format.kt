package xyz.jeng.jengtube.data

import java.util.Locale

object Format {
    fun compactNumber(value: Long): String = when {
        value < 0 -> ""
        value < 1_000 -> value.toString()
        value < 1_000_000 -> trim(value / 1_000.0) + "K"
        value < 1_000_000_000 -> trim(value / 1_000_000.0) + "M"
        else -> trim(value / 1_000_000_000.0) + "B"
    }

    private fun trim(v: Double): String =
        if (v >= 10) v.toLong().toString() else String.format(Locale.US, "%.1f", v).removeSuffix(".0")

    fun views(value: Long): String = if (value < 0) "" else "${compactNumber(value)} views"

    fun subscribers(value: Long): String = if (value < 0) "" else "${compactNumber(value)} subscribers"

    fun duration(seconds: Long): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun millis(ms: Long): String = duration(ms.coerceAtLeast(0) / 1000).ifEmpty { "0:00" }

    /** "Channel · 1.2M views · 3 days ago", skipping empty parts. */
    fun metaLine(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
}
