package xyz.jeng.jengtube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last Home feed of each category, saved on the phone so Home shows videos instantly at
 * launch while a fresh feed loads in the background. Each account has its own.
 */
class HomeCache(private val dir: File) {
    data class Entry(val items: List<VideoItem>, val note: String?, val savedAt: Long)

    private fun file(account: String, key: String): File {
        val name = key.replace(Regex("[^a-z0-9_]"), "_")
        return File(dir, "home_cache_${name}_${Integer.toHexString(account.hashCode())}.json")
    }

    suspend fun read(account: String, key: String): Entry? = withContext(Dispatchers.IO) {
        runCatching {
            val f = file(account, key)
            if (!f.exists()) return@runCatching null
            val json = JSONObject(f.readText())
            val array = json.getJSONArray("items")
            val items = (0 until array.length()).map { array.getJSONObject(it).toVideoItem() }
            Entry(items, json.optString("note").ifEmpty { null }, json.optLong("savedAt"))
        }.getOrNull()
    }

    suspend fun write(account: String, key: String, items: List<VideoItem>, note: String?, savedAt: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        runCatching {
            val json = JSONObject()
                .put("savedAt", savedAt)
                .put("note", note ?: "")
                .put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
            val f = file(account, key)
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
