package xyz.jeng.jengtube.notifications

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.time.OffsetDateTime
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Channels' newest videos from YouTube's public RSS feeds. Unlike the YouTube Data API they cost no
 * quota, which all users of the app share (10,000 units a day; one check used a unit per channel).
 */
object UploadFeed {
    data class Upload(val videoId: String, val title: String, val thumbnailUrl: String?, val publishedAt: Long)

    /**
     * The newest uploads by channel id. Channels whose feed couldn't be read are left out (the next
     * check gets them). Null when none could be read: YouTube's feeds are down or refuse this network.
     */
    suspend fun fetch(client: OkHttpClient, channelIds: List<String>): Map<String, List<Upload>>? = coroutineScope {
        val limit = Semaphore(6)
        val found = channelIds.map { id ->
            async { limit.withPermit { withContext(Dispatchers.IO) { runCatching { read(client, id) }.getOrNull() }?.let { id to it } } }
        }.awaitAll().filterNotNull().toMap()
        found.takeIf { it.isNotEmpty() || channelIds.isEmpty() }
    }

    /** Null when there's no feed: also the answer for a channel without regular videos. */
    private fun read(client: OkHttpClient, channelId: String): List<Upload>? {
        // "UULF" + the channel id: only long-form uploads, no Shorts and no live streams.
        val url = "https://www.youtube.com/feeds/videos.xml?playlist_id=UULF" + channelId.removePrefix("UC")
        return client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) parse(response.body.string()) else null
        }
    }

    internal fun parse(xml: String): List<Upload> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val entries = document.getElementsByTagName("entry")
        return (0 until entries.length).mapNotNull { i ->
            val entry = entries.item(i) as? Element ?: return@mapNotNull null
            fun text(tag: String) = entry.getElementsByTagName(tag).item(0)?.textContent?.trim()?.ifEmpty { null }
            Upload(
                videoId = text("yt:videoId") ?: return@mapNotNull null,
                title = text("title").orEmpty(),
                thumbnailUrl = (entry.getElementsByTagName("media:thumbnail").item(0) as? Element)?.getAttribute("url")?.ifEmpty { null },
                publishedAt = runCatching { OffsetDateTime.parse(text("published")).toInstant().toEpochMilli() }.getOrNull()
                    ?: return@mapNotNull null,
            )
        }
    }
}
