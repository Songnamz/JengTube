package xyz.jeng.jengtube.data

import android.util.Xml
import androidx.core.text.HtmlCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import xyz.jeng.jengtube.extractor.DownloaderImpl

/** One caption line: shown from [startMs] until [endMs]. */
data class TranscriptLine(val startMs: Long, val endMs: Long, val text: String)

/**
 * A video's captions as plain timed lines, for the second subtitle line and for searching inside a
 * video. Uses YouTube's simplest caption format (srv1: `<text start="1.2" dur="3.4">…</text>`), and
 * YouTube's own machine translation when asked (`tlang`).
 */
object Transcripts {
    private val cache = object : LinkedHashMap<String, List<TranscriptLine>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TranscriptLine>>?) = size > 8
    }

    /** The srv1 address for a caption track's address, optionally translated to [translateTo] ("th"). */
    fun srv1Url(captionUrl: String, translateTo: String? = null): String {
        var base = captionUrl
            .replace(Regex("[&?]fmt=[^&]*"), "")
            .replace(Regex("[&?]tlang=[^&]*"), "")
        if (!base.contains('?') && base.contains('&')) base = base.replaceFirst('&', '?')
        val sep = if (base.contains('?')) "&" else "?"
        return base + sep + "fmt=srv1" + (translateTo?.let { "&tlang=$it" } ?: "")
    }

    /**
     * YouTube answered "too many requests" (HTTP 429), which it does often for translated captions.
     * Nothing the app can fix: shown as a note, not reported as an error.
     */
    class RateLimited : Exception(xyz.jeng.jengtube.i18n.tr("YouTube is limiting caption requests right now. Try again in a few minutes."))

    /** After a 429, no caption requests until then: asking again only makes YouTube stricter. */
    @Volatile private var coolDownUntil = 0L

    suspend fun load(url: String): List<TranscriptLine> {
        synchronized(cache) { cache[url] }?.let { return it }
        if (System.currentTimeMillis() < coolDownUntil) throw RateLimited()
        val lines = withContext(Dispatchers.IO) { fetchWithRetry(url) }
        if (lines.isNotEmpty()) synchronized(cache) { cache[url] = lines }
        return lines
    }

    private const val COOL_DOWN_MS = 10 * 60 * 1000L

    /** One more try after a pause on a 429, then leave YouTube alone for [COOL_DOWN_MS]. */
    private suspend fun fetchWithRetry(url: String): List<TranscriptLine> {
        repeat(2) { attempt ->
            fetch(url)?.let { return it }
            if (attempt == 0) kotlinx.coroutines.delay(2_500)
        }
        coolDownUntil = System.currentTimeMillis() + COOL_DOWN_MS
        throw RateLimited()
    }

    /** The lines, or null when YouTube said 429. */
    private fun fetch(url: String): List<TranscriptLine>? {
        val request = okhttp3.Request.Builder().url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build()
        return DownloaderImpl.getInstance().client.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> parse(response.body.string())
                response.code == 429 -> null
                else -> error("Captions: HTTP ${response.code}")
            }
        }
    }

    private fun parse(xml: String): List<TranscriptLine> {
        if (xml.isBlank()) return emptyList()
        val parser = Xml.newPullParser()
        parser.setInput(xml.reader())
        val lines = mutableListOf<TranscriptLine>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "text") {
                val start = parser.getAttributeValue(null, "start")?.toDoubleOrNull()
                val dur = parser.getAttributeValue(null, "dur")?.toDoubleOrNull() ?: 0.0
                val raw = parser.nextText().orEmpty()
                // srv1 escapes HTML once more inside the XML ("&amp;#39;"): decode that too.
                val text = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
                if (start != null && text.isNotEmpty()) {
                    val startMs = (start * 1000).toLong()
                    lines += TranscriptLine(startMs, startMs + (dur * 1000).toLong().coerceAtLeast(500), text)
                }
            }
            event = parser.next()
        }
        return lines
    }

    /** The line playing at [positionMs], or null. [lines] are in time order. */
    fun lineAt(lines: List<TranscriptLine>, positionMs: Long): TranscriptLine? {
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= positionMs) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return lines.getOrNull(found)?.takeIf { positionMs < it.endMs }
    }
}
