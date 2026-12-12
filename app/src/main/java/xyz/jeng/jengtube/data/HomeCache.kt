package xyz.jeng.jengtube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last Home feed of each category, saved on the phone so Home shows videos instantly at
 * launch while a fresh feed loads in the background.
 */
class HomeCache(private val dir: File) {
    data class Entry(val items: List<VideoItem>, val note: String?, val savedAt: Long)

    private fun file(key: String) = File(dir, "home_cache_${key.replace(Regex("[^a-z0-9_]"), "_")}.json")

    suspend fun read(key: String): Entry? = withContext(Dispatchers.IO) {
        runCatching {
            val f = file(key)
            if (!f.exists()) return@runCatching null
            val json = JSONObject(f.readText())
            val array = json.getJSONArray("items")
            val items = (0 until array.length()).map { array.getJSONObject(it).toVideoItem() }
            Entry(items, json.optString("note").ifEmpty { null }, json.optLong("savedAt"))
        }.getOrNull()
    }

    suspend fun write(key: String, items: List<VideoItem>, note: String?) = withContext(Dispatchers.IO) {
        runCatching {
            val json = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("note", note ?: "")
                .put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
            val f = file(key)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(f)
        }
    }

    private fun VideoItem.toJson() = JSONObject()
        .put("url", url).put("id", id).put("title", title)
        .put("thumbnailUrl", thumbnailUrl ?: "").put("channelName", channelName)
        .put("channelUrl", channelUrl ?: "").put("channelAvatarUrl", channelAvatarUrl ?: "")
        .put("viewCount", viewCount).put("durationSeconds", durationSeconds)
        .put("uploadedText", uploadedText ?: "").put("isLive", isLive)

    private fun JSONObject.toVideoItem() = VideoItem(
        url = getString("url"),
        id = getString("id"),
        title = optString("title"),
        thumbnailUrl = optString("thumbnailUrl").ifEmpty { null },
        channelName = optString("channelName"),
        channelUrl = optString("channelUrl").ifEmpty { null },
        channelAvatarUrl = optString("channelAvatarUrl").ifEmpty { null },
        viewCount = optLong("viewCount", -1),
        durationSeconds = optLong("durationSeconds", -1),
        uploadedText = optString("uploadedText").ifEmpty { null },
        isLive = optBoolean("isLive"),
    ).also { AvatarCache.put(it.channelUrl, it.channelAvatarUrl) }
}
