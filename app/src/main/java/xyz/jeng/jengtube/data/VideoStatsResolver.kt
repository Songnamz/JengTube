package xyz.jeng.jengtube.data

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import xyz.jeng.jengtube.account.GoogleAccount
import java.util.concurrent.ConcurrentHashMap

/**
 * Fills in view counts and upload times that a feed came without. YouTube's mixes (the "For you"
 * feed) list only title, channel and length.
 *
 * Signed in: one YouTube Data API request per 50 videos. Signed out: YouTube's watch-page data
 * for each video, a few at a time. Results are kept for the whole session.
 */
class VideoStatsResolver(private val account: GoogleAccount) {

    private data class Stats(val views: Long, val uploaded: String?)

    private val cache = ConcurrentHashMap<String, Stats>()

    private fun VideoItem.missingStats() = !isLive && (viewCount < 0 || uploadedText.isNullOrBlank())

    suspend fun fill(items: List<VideoItem>): List<VideoItem> {
        val missing = items.filter { it.missingStats() && !cache.containsKey(it.id) }.map { it.id }.distinct()
        if (missing.isNotEmpty()) {
            if (account.isSignedIn) {
                runCatching { account.api.videoStats(missing) }.getOrNull()?.forEach { (id, stats) ->
                    cache[id] = Stats(stats.first, stats.second)
                }
            }
            val stillMissing = missing.filter { !cache.containsKey(it) }.take(MAX_PAGE_LOOKUPS)
            if (stillMissing.isNotEmpty()) {
                coroutineScope {
                    val limit = Semaphore(6)
                    stillMissing.map { id ->
                        async { limit.withPermit { runCatching { watchPageStats(id) }.getOrNull()?.let { cache[id] = it } } }
                    }.awaitAll()
                }
            }
        }
        return items.map { item ->
            val stats = cache[item.id]
            if (stats == null || !item.missingStats()) item
            else item.copy(
                viewCount = if (item.viewCount >= 0) item.viewCount else stats.views,
                uploadedText = item.uploadedText?.takeIf { it.isNotBlank() } ?: stats.uploaded,
            )
        }
    }

    /** View count and "3 years ago" from the watch page's data (YouTube's "next" endpoint). */
    private suspend fun watchPageStats(videoId: String): Stats? = withContext(Dispatchers.IO) {
        val body = JsonWriter.string(
            YoutubeParsingHelper.prepareDesktopJsonBuilder(ENGLISH, ContentCountry.DEFAULT)
                .value("videoId", videoId)
                .value("contentCheckOk", true)
                .value("racyCheckOk", true)
                .done()
        ).toByteArray(Charsets.UTF_8)
        val data = YoutubeParsingHelper.getJsonPostResponse("next", body, ENGLISH)
        val contents: JsonArray = data.getObject("contents")
            .getObject("twoColumnWatchNextResults")
            .getObject("results")
            .getObject("results")
            .getArray("contents")
        val primary: JsonObject = contents.asSequence()
            .mapNotNull { (it as? JsonObject)?.getObject("videoPrimaryInfoRenderer") }
            .firstOrNull { it.isNotEmpty() } ?: return@withContext null
        val viewRenderer = primary.getObject("viewCount").getObject("videoViewCountRenderer")
        // "1,846,426,514 views"; originalViewCount is often "0", so it's only a fallback.
        val views = textOf(viewRenderer.getObject("viewCount"))?.filter { it.isDigit() }?.toLongOrNull()
            ?: viewRenderer.getString("originalViewCount")?.toLongOrNull()?.takeIf { it > 0 }
            ?: -1L
        val uploaded = textOf(primary.getObject("relativeDateText")) ?: textOf(primary.getObject("dateText"))
        if (views < 0 && uploaded == null) null else Stats(views, uploaded)
    }

    private fun textOf(obj: JsonObject?): String? {
        if (obj == null || obj.isEmpty()) return null
        obj.getString("simpleText")?.let { return it.trim().ifEmpty { null } }
        val runs = obj.getArray("runs") ?: return null
        return runs.joinToString("") { (it as? JsonObject)?.getString("text").orEmpty() }.trim().ifEmpty { null }
    }

    private companion object {
        const val MAX_PAGE_LOOKUPS = 80
        // English text, so "3 years ago" can be shown in Thai by Format.uploaded like everywhere else.
        val ENGLISH = Localization("en", "US")
    }
}
