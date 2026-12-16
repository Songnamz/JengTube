package xyz.jeng.jengtube.player

import android.net.Uri
import androidx.core.text.HtmlCompat
import androidx.media3.common.MediaMetadata
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import xyz.jeng.jengtube.data.best
import xyz.jeng.jengtube.data.toPlaylists
import xyz.jeng.jengtube.data.toVideoItems

/** What the video page shows, from NewPipe's stream info. */
internal fun StreamInfo.toDetails() = VideoDetails(
    title = name.orEmpty(),
    channelName = uploaderName.orEmpty(),
    channelUrl = uploaderUrl,
    channelAvatarUrl = uploaderAvatars.best(240).also { xyz.jeng.jengtube.data.AvatarCache.put(uploaderUrl, it) },
    subscriberCount = uploaderSubscriberCount,
    viewCount = viewCount,
    likeCount = likeCount,
    uploadedText = textualUploadDate,
    description = description?.let { d ->
        if (d.type() == Description.Type.HTML) {
            HtmlCompat.fromHtml(d.content(), HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
        } else {
            d.content()
        }
    }.orEmpty(),
    thumbnailUrl = thumbnails.best(),
    durationSeconds = duration,
    isLive = streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM,
    related = relatedItems.toVideoItems(),
    relatedPlaylists = relatedItems.toPlaylists(),
    chapters = streamSegments.orEmpty().map { Chapter(it.title.orEmpty(), it.startTimeSeconds * 1000L, it.previewUrl) },
    // The sharpest set of preview frames YouTube offers, for the picture above the seek bar.
    storyboard = runCatching { previewFrames.orEmpty() }.getOrDefault(emptyList())
        .filter { it.urls.isNotEmpty() && it.durationPerFrame > 0 && it.framesPerPageX > 0 && it.framesPerPageY > 0 }
        .maxByOrNull { it.frameWidth }
        ?.let { Storyboard(it.urls, it.frameWidth, it.frameHeight, it.totalCount, it.durationPerFrame, it.framesPerPageX, it.framesPerPageY) },
)

/** Title, channel and picture for the notification and lock screen. */
internal fun StreamInfo.toMetadata(): MediaMetadata = MediaMetadata.Builder()
    .setTitle(name)
    .setArtist(uploaderName)
    .setDisplayTitle(name)
    .setArtworkUri(thumbnails.best()?.let(Uri::parse))
    .build()

/** The same for whatever is playing, from the UI state (also before details have loaded). */
internal fun PlaybackUiState.toMetadata(): MediaMetadata = MediaMetadata.Builder()
    .setTitle(title.ifEmpty { "JengTube" })
    .setDisplayTitle(title)
    .setArtist(channelName)
    .setArtworkUri(thumbnailUrl?.let(Uri::parse))
    .build()

/** An error and its causes in one line: "outer ← inner ← root". */
internal fun rootMessage(e: Throwable): String {
    var t: Throwable = e
    val parts = mutableListOf<String>()
    while (true) {
        parts += (t.message ?: t.javaClass.simpleName)
        t = t.cause ?: break
        if (parts.size > 4) break
    }
    return parts.distinct().joinToString(" ← ")
}

/** The time a shared link asks to start at (…?t=1m30s, &start=90, #t=90), in ms, or null. */
internal fun startTimeOf(url: String): Long? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    val t = runCatching { uri.getQueryParameter("t") ?: uri.getQueryParameter("start") }.getOrNull()
        ?: uri.fragment?.removePrefix("t=")?.takeIf { uri.fragment?.startsWith("t=") == true }
        ?: return null
    return parseLinkTime(t)
}

/** "90", "90s", "1m30s", "1h2m3s" → ms; null if it isn't a time or is 0. */
internal fun parseLinkTime(t: String): Long? {
    t.toLongOrNull()?.let { return (it * 1000).takeIf { ms -> ms > 0 } }
    val match = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$").matchEntire(t) ?: return null
    val (h, m, sec) = match.destructured
    val total = (h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (sec.toLongOrNull() ?: 0)
    return (total * 1000).takeIf { it > 0 }
}
