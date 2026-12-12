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

/** Shorts tab: only Shorts. */
fun InfoItem.toShortItemOrNull(): VideoItem? {
    val item = this as? StreamInfoItem ?: return null
    if (!item.isShort()) return null
    return item.toVideoItem()
}

/**
 * Channel pictures seen anywhere in the app (search, trending, video pages), reused for lists
 * that come without them, such as mixes in "For you".
 */
object AvatarCache {
    private val byChannel = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun put(channelUrl: String?, avatarUrl: String?) {
        if (!channelUrl.isNullOrBlank() && !avatarUrl.isNullOrBlank()) byChannel[channelUrl] = avatarUrl
    }
    fun get(channelUrl: String?): String? = channelUrl?.let { byChannel[it] }
}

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
