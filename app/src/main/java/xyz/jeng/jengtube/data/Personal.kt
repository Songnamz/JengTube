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

/** "Not interested" videos and "Don't recommend channel" channels, kept out of Home and Up next. */
class FeedFilter(context: Context) {
    private val prefs = context.getSharedPreferences("feed_filter", Context.MODE_PRIVATE)

    data class Hidden(val videos: Set<String> = emptySet(), val channels: Set<String> = emptySet()) {
        fun allows(item: VideoItem): Boolean =
            item.id !in videos && channelKey(item.channelUrl, item.channelName) !in channels
        val isEmpty get() = videos.isEmpty() && channels.isEmpty()
    }

    private val _hidden = MutableStateFlow(
        Hidden(prefs.getStringSet("videos", null).orEmpty(), prefs.getStringSet("channels", null).orEmpty())
    )
    val hidden: StateFlow<Hidden> = _hidden.asStateFlow()

    fun allows(item: VideoItem) = _hidden.value.allows(item)

    fun hideVideo(item: VideoItem) = save(_hidden.value.copy(videos = _hidden.value.videos + item.id))

    fun hideChannel(item: VideoItem) =
        save(_hidden.value.copy(channels = _hidden.value.channels + channelKey(item.channelUrl, item.channelName)))

    /** Takes back the last "Not interested" or "Don't recommend channel" for [item]. */
    fun undo(item: VideoItem) = save(
        Hidden(_hidden.value.videos - item.id, _hidden.value.channels - channelKey(item.channelUrl, item.channelName))
    )

    fun clear() = save(Hidden())

    private fun save(value: Hidden) {
        _hidden.value = value
        prefs.edit().putStringSet("videos", value.videos).putStringSet("channels", value.channels).apply()
    }

    companion object {
        /** The channel's id from its URL when known (names can repeat), else its name. */
        fun channelKey(url: String?, name: String): String =
            url?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { "id:$it" } ?: "name:${name.trim().lowercase()}"
    }
}

/** A history entry as a video card's data (for playing it again). */
fun WatchHistoryEntry.toVideoItem() = VideoItem(
    url = url, id = videoId, title = title, thumbnailUrl = thumbnailUrl, channelName = channelName,
    channelUrl = null, channelAvatarUrl = null, viewCount = -1, durationSeconds = durationSeconds,
    uploadedText = null, isLive = false,
)
