package xyz.jeng.jengtube.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.json.JSONArray
import org.json.JSONObject
import xyz.jeng.jengtube.data.db.WatchHistoryDao
import xyz.jeng.jengtube.data.db.WatchHistoryEntry

/**
 * How far you got in each video you watched (0..1), for the red bar on thumbnails, and the videos
 * you started but didn't finish, for "Continue watching".
 */
class WatchProgress(dao: WatchHistoryDao) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val fractions: StateFlow<Map<String, Float>> = dao.all()
        .map { list -> list.mapNotNull { e -> e.fraction()?.let { e.videoId to it } }.toMap() }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val unfinished: StateFlow<List<WatchHistoryEntry>> = dao.all()
        .map { list ->
            list.filter { e ->
                val f = e.fraction() ?: return@filter false
                e.positionMs > 10_000 && f < 0.95f
            }.take(15)
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private fun WatchHistoryEntry.fraction(): Float? =
        if (durationSeconds > 0 && positionMs > 0) (positionMs / (durationSeconds * 1000f)).coerceIn(0f, 1f) else null
}

/**
 * What you don't want to see:
 * - "Not interested" videos and "Don't recommend channel" channels stay out of Home and Up next;
 * - blocked channels disappear everywhere: feeds, search, Up next, Subscriptions, autoplay.
 * Settings > Blocked and hidden lists them all and can take each one back.
 */
class FeedFilter(context: Context) {
    private val prefs = context.getSharedPreferences("feed_filter", Context.MODE_PRIVATE)

    /** A channel, by its id when known (names can repeat), else by its name. */
    data class ChannelRef(val id: String?, val name: String, val avatarUrl: String? = null) {
        val key get() = id?.let { "id:$it" } ?: "name:${name.trim().lowercase()}"

        fun matches(url: String?, otherName: String): Boolean {
            val otherId = channelIdOf(url)
            return if (id != null && otherId != null) id == otherId
            else name.isNotBlank() && name.trim().equals(otherName.trim(), ignoreCase = true)
        }
    }

    data class VideoRef(val id: String, val title: String = "", val channelName: String = "", val thumbnailUrl: String? = null)

    data class Hidden(
        val videos: List<VideoRef> = emptyList(),
        val notRecommended: List<ChannelRef> = emptyList(),
        val blocked: List<ChannelRef> = emptyList(),
        /** Words that hide any video whose title contains them (spoilers, topics you're tired of). */
        val keywords: List<String> = emptyList(),
    ) {
        private val videoIds = videos.map { it.id }.toSet()
        private val lowerKeywords = keywords.map { it.lowercase() }

        fun isBlocked(channelUrl: String?, channelName: String) = blocked.any { it.matches(channelUrl, channelName) }

        /** The title contains one of your hidden words. */
        fun hasHiddenWord(title: String): Boolean {
            if (lowerKeywords.isEmpty()) return false
            val t = title.lowercase()
            return lowerKeywords.any { t.contains(it) }
        }

        /** Shown anywhere: its channel isn't blocked and its title has none of your hidden words. */
        fun visible(item: VideoItem) = !isBlocked(item.channelUrl, item.channelName) && !hasHiddenWord(item.title)

        /** Shown as a recommendation (Home, Up next, autoplay). */
        fun allows(item: VideoItem) =
            visible(item) && item.id !in videoIds && notRecommended.none { it.matches(item.channelUrl, item.channelName) }

        val isEmpty get() = videos.isEmpty() && notRecommended.isEmpty() && blocked.isEmpty() && keywords.isEmpty()
    }

    private val _hidden = MutableStateFlow(load())
    val hidden: StateFlow<Hidden> = _hidden.asStateFlow()

    fun allows(item: VideoItem) = _hidden.value.allows(item)

    fun hideVideo(item: VideoItem) = update {
        copy(videos = videos.filter { v -> v.id != item.id } + VideoRef(item.id, item.title, item.channelName, item.thumbnailUrl))
    }

    fun hideChannel(item: VideoItem) = update {
        val ref = ChannelRef(channelIdOf(item.channelUrl), item.channelName, item.channelAvatarUrl)
        copy(notRecommended = notRecommended.filter { it.key != ref.key } + ref)
    }

    fun block(channelUrl: String?, name: String, avatarUrl: String?) = update {
        val ref = ChannelRef(channelIdOf(channelUrl), name, avatarUrl)
        copy(blocked = blocked.filter { it.key != ref.key } + ref)
    }

    fun unblock(channelUrl: String?, name: String) = update { copy(blocked = blocked.filterNot { it.matches(channelUrl, name) }) }

    fun remove(video: VideoRef) = update { copy(videos = videos - video) }
    fun removeNotRecommended(channel: ChannelRef) = update { copy(notRecommended = notRecommended - channel) }
    fun removeBlocked(channel: ChannelRef) = update { copy(blocked = blocked - channel) }

    fun clear() = update { Hidden() }

    /** Hides every video with [word] in its title (ignoring case). */
    fun addKeyword(word: String) {
        val w = word.trim()
        if (w.isEmpty()) return
        update { if (keywords.any { it.equals(w, ignoreCase = true) }) this else copy(keywords = keywords + w) }
    }

    fun removeKeyword(word: String) = update { copy(keywords = keywords - word) }

    /** Everything hidden or blocked, as JSON (for backups). */
    fun exportJson(): String = toJson(_hidden.value)

    /** Adds what a backup hid or blocked to what's hidden now. Returns how many entries were new. */
    fun importJson(json: String): Int {
        val incoming = fromJson(json)
        val now = _hidden.value
        val newVideos = incoming.videos.filter { v -> now.videos.none { it.id == v.id } }
        val newNotRecommended = incoming.notRecommended.filter { c -> now.notRecommended.none { it.key == c.key } }
        val newBlocked = incoming.blocked.filter { c -> now.blocked.none { it.key == c.key } }
        val newKeywords = incoming.keywords.filter { k -> now.keywords.none { it.equals(k, ignoreCase = true) } }
        update {
            copy(
                videos = videos + newVideos,
                notRecommended = notRecommended + newNotRecommended,
                blocked = blocked + newBlocked,
                keywords = keywords + newKeywords,
            )
        }
        return newVideos.size + newNotRecommended.size + newBlocked.size + newKeywords.size
    }

    private fun update(change: Hidden.() -> Hidden) {
        val value = _hidden.value.change()
        _hidden.value = value
        prefs.edit().putString(KEY, toJson(value)).apply()
    }

    private fun load(): Hidden {
        prefs.getString(KEY, null)?.let { json -> runCatching { return fromJson(json) } }
        // Older versions kept bare ids ("id:UC…" / "name:…" for channels).
        val videos = prefs.getStringSet("videos", null).orEmpty().map { VideoRef(it) }
        val channels = prefs.getStringSet("channels", null).orEmpty().map { key ->
            if (key.startsWith("id:")) ChannelRef(key.removePrefix("id:"), "") else ChannelRef(null, key.removePrefix("name:"))
        }
        return Hidden(videos, channels)
    }

    private fun toJson(h: Hidden): String {
        fun channels(list: List<ChannelRef>) = JSONArray().apply {
            list.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("avatar", it.avatarUrl)) }
        }
        return JSONObject()
            .put("videos", JSONArray().apply {
                h.videos.forEach {
                    put(JSONObject().put("id", it.id).put("title", it.title).put("channel", it.channelName).put("thumb", it.thumbnailUrl))
                }
            })
            .put("notRecommended", channels(h.notRecommended))
            .put("blocked", channels(h.blocked))
            .put("keywords", JSONArray(h.keywords))
            .toString()
    }

    private fun fromJson(json: String): Hidden {
        val o = JSONObject(json)
        fun JSONObject.str(name: String) = optString(name, "").takeIf { has(name) && !isNull(name) && it.isNotEmpty() }
        fun channels(name: String) = o.optJSONArray(name)?.let { a ->
            (0 until a.length()).map { i -> a.getJSONObject(i).let { ChannelRef(it.str("id"), it.str("name").orEmpty(), it.str("avatar")) } }
        }.orEmpty()
        val videos = o.optJSONArray("videos")?.let { a ->
            (0 until a.length()).map { i ->
                a.getJSONObject(i).let { VideoRef(it.getString("id"), it.str("title").orEmpty(), it.str("channel").orEmpty(), it.str("thumb")) }
            }
        }.orEmpty()
        val keywords = o.optJSONArray("keywords")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        return Hidden(videos, channels("notRecommended"), channels("blocked"), keywords)
    }

    companion object {
        private const val KEY = "v2"

        /** "UC…" from a channel URL (…/channel/UC…), or null. */
        fun channelIdOf(url: String?): String? =
            url?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() && !it.contains(':') }
    }
}

/** A history entry as a video card's data (for playing it again). */
fun WatchHistoryEntry.toVideoItem() = VideoItem(
    url = url, id = videoId, title = title, thumbnailUrl = thumbnailUrl, channelName = channelName,
    channelUrl = null, channelAvatarUrl = null, viewCount = -1, durationSeconds = durationSeconds,
    uploadedText = null, isLive = false,
)
