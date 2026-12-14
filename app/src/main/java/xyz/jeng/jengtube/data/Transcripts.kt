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

    suspend fun load(url: String): List<TranscriptLine> {
        synchronized(cache) { cache[url] }?.let { return it }
        val lines = withContext(Dispatchers.IO) {
            val request = okhttp3.Request.Builder().url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build()
            DownloaderImpl.getInstance().client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Captions: HTTP ${response.code}")
                parse(response.body.string())
            }
        }
        if (lines.isNotEmpty()) synchronized(cache) { cache[url] = lines }
        return lines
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
