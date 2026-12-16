package xyz.jeng.jengtube.data

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

data class VideoItem(
    val url: String,
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val channelName: String,
    val channelUrl: String?,
    val channelAvatarUrl: String?,
    val viewCount: Long,
    val durationSeconds: Long,
    val uploadedText: String?,
    val isLive: Boolean,
)

fun videoIdOf(url: String): String? = try {
    YoutubeStreamLinkHandlerFactory.getInstance().getId(url)
} catch (_: Exception) {
    null
}

/** Picks the largest image not taller than [maxHeight], falling back to whatever exists. */
fun List<Image>.best(maxHeight: Int = 720): String? {
    if (isEmpty()) return null
    val known = filter { it.height > 0 }
    return (known.filter { it.height <= maxHeight }.maxByOrNull { it.height }
        ?: known.minByOrNull { it.height }
        ?: first()).url
}

/** Shorts never show up in JengTube: flagged Shorts, /shorts/ links and anything under 60 s. */
fun StreamInfoItem.isShort(): Boolean =
    isShortFormContent ||
        url.contains("/shorts/") ||
        (streamType == StreamType.VIDEO_STREAM && duration in 1..60)

/** Regular feeds: Shorts are left out (they have their own tab). */
fun InfoItem.toVideoItemOrNull(): VideoItem? {
    val item = this as? StreamInfoItem ?: return null
    if (item.isShort()) return null
    return item.toVideoItem()
}

/**
 * Channel pictures seen anywhere in the app (search, trending, video pages), reused for lists
 * that come without them, such as mixes in "For you".
 */
object AvatarCache {
    private val byChannel = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var file: java.io.File? = null
    @Volatile private var dirty = false

    fun put(channelUrl: String?, avatarUrl: String?) {
        if (channelUrl.isNullOrBlank() || avatarUrl.isNullOrBlank()) return
        val key = keyOf(channelUrl)
        if (byChannel.put(key, avatarUrl) != avatarUrl) dirty = true
    }

    fun get(channelUrl: String?): String? = channelUrl?.let { byChannel[keyOf(it)] }

    /** Channel URLs come as https://www.youtube.com/channel/UC... or m.youtube.com; key by channel id. */
    private fun keyOf(url: String): String = url.substringAfter("/channel/", "").substringBefore('/').substringBefore('?').ifEmpty { url }

    /** Loads pictures saved on the phone (call once at startup, off the main thread). */
    fun attach(dir: java.io.File) {
        val f = java.io.File(dir, "channel_avatars.json")
        file = f
        runCatching {
            if (f.exists()) {
                val json = org.json.JSONObject(f.readText())
                json.keys().forEach { k -> byChannel.putIfAbsent(k, json.getString(k)) }
            }
        }
    }

    fun save() {
        val f = file ?: return
        if (!dirty) return
        dirty = false
        runCatching {
            val json = org.json.JSONObject()
            byChannel.entries.take(5000).forEach { (k, v) -> json.put(k, v) }
            val tmp = java.io.File(f.path + ".tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(f)
        }
    }
}

/** Also Shorts and very short videos, for places that show exactly what's there (playlists, the Shorts tab). */
fun InfoItem.toAnyVideoItem(): VideoItem? = (this as? StreamInfoItem)?.toVideoItem()

fun List<InfoItem>.toAnyVideoItems(): List<VideoItem> = mapNotNull { it.toAnyVideoItem() }.distinctBy { it.id }

fun watchUrl(videoId: String) = "https://www.youtube.com/watch?v=$videoId"

fun videoThumbnail(videoId: String) = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

private fun StreamInfoItem.toVideoItem(): VideoItem? {
    val item = this
    val id = videoIdOf(item.url) ?: return null
    val avatar = item.uploaderAvatars.best(240)
    AvatarCache.put(item.uploaderUrl, avatar)
    return VideoItem(
        url = item.url,
        id = id,
        title = item.name.orEmpty(),
        thumbnailUrl = item.thumbnails.best(),
        channelName = item.uploaderName.orEmpty(),
        channelUrl = item.uploaderUrl,
        channelAvatarUrl = avatar ?: AvatarCache.get(item.uploaderUrl),
        viewCount = item.viewCount,
        durationSeconds = item.duration,
        uploadedText = item.textualUploadDate,
        isLive = item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM,
    )
}

fun List<InfoItem>.toVideoItems(): List<VideoItem> = mapNotNull { it.toVideoItemOrNull() }.distinctBy { it.id }
