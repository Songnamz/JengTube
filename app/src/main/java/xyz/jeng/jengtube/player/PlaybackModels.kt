package xyz.jeng.jengtube.player

import xyz.jeng.jengtube.data.SearchResult
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.sponsor.SkipSegment

data class VideoDetails(
    val title: String,
    val channelName: String,
    val channelUrl: String?,
    val channelAvatarUrl: String?,
    val subscriberCount: Long,
    val viewCount: Long,
    val likeCount: Long,
    val uploadedText: String?,
    val description: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val isLive: Boolean,
    val related: List<VideoItem>,
    val chapters: List<Chapter> = emptyList(),
    val storyboard: Storyboard? = null,
    /** Mixes and playlists YouTube suggests next to [related]. */
    val relatedPlaylists: List<SearchResult.Playlist> = emptyList(),
)

data class Chapter(val title: String, val startMs: Long, val thumbnailUrl: String?)

/**
 * YouTube's preview frames: sprite pages of [perRow] x [perColumn] frames of [frameWidth] x
 * [frameHeight] px, one frame every [msPerFrame].
 */
data class Storyboard(
    val pageUrls: List<String>,
    val frameWidth: Int,
    val frameHeight: Int,
    val frameCount: Int,
    val msPerFrame: Int,
    val perRow: Int,
    val perColumn: Int,
) {
    /** The sprite page and the frame's top-left corner in it, for [positionMs]. */
    fun frameAt(positionMs: Long): Triple<String, Int, Int>? {
        if (frameCount <= 0) return null
        val index = (positionMs / msPerFrame).toInt().coerceIn(0, frameCount - 1)
        val perPage = perRow * perColumn
        val page = index / perPage
        val url = pageUrls.getOrNull(page) ?: return null
        val inPage = index % perPage
        return Triple(url, (inPage % perRow) * frameWidth, (inPage / perRow) * frameHeight)
    }
}

enum class PlayerMode { NATIVE, WEB }

data class PlaybackUiState(
    val url: String? = null,
    val videoId: String? = null,
    /** Shown while loading, from the card that was tapped. */
    val preview: VideoItem? = null,
    val details: VideoDetails? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val mode: PlayerMode = PlayerMode.NATIVE,
    /** Why the web player is in use (null if chosen from the saved list). */
    val webReason: String? = null,
    val qualities: List<QualityOption> = emptyList(),
    val selectedQuality: QualityOption? = null,
    val captions: List<CaptionOption> = emptyList(),
    val selectedCaption: CaptionOption? = null,
    val speed: Float = 1f,
    /** What plays next (autoplay, "next" button). */
    val upNext: VideoItem? = null,
    /** Videos the user chose with "Play next" / "Add to queue"; they play before the related ones. */
    val queue: List<VideoItem> = emptyList(),
    /** The playlist, album or mix the current video plays in. */
    val playlist: PlayingPlaylist? = null,
    val autoplay: Boolean = true,
    /** Repeat the current video (off again for the next video). */
    val loop: Boolean = false,
    val hasPrevious: Boolean = false,
    /** True while the full video screen is shown (false = mini player). */
    val expanded: Boolean = false,
    /** SponsorBlock parts of this video (shown on the seek bar). */
    val segments: List<SkipSegment> = emptyList(),
    /** Just skipped automatically: "Skipped sponsor · Undo". */
    val skipNotice: SkipSegment? = null,
    /** Playing a part that isn't skipped automatically: offer a Skip button. */
    val activeSegment: SkipSegment? = null,
    /** Playing a downloaded file. */
    val offline: Boolean = false,
    /** Playing a downloaded audio file (no picture: show the thumbnail). */
    val offlineAudio: Boolean = false,
    /** A second subtitle line shown at the top, e.g. Thai while the normal captions are English. */
    val secondCaption: SecondCaption? = null,
    val secondLines: List<xyz.jeng.jengtube.data.TranscriptLine> = emptyList(),
    /** Why the second line isn't showing (e.g. YouTube limiting requests), shown briefly. */
    val secondCaptionNote: String? = null,
) {
    val hasVideo get() = url != null
    val isWeb get() = mode == PlayerMode.WEB
    /** Something you chose comes next (queue or playlist), which plays even with autoplay off. */
    val hasMoreInLine get() = queue.isNotEmpty() || playlist?.next != null
    val title get() = details?.title ?: preview?.title.orEmpty()
    val channelName get() = details?.channelName ?: preview?.channelName.orEmpty()
    val thumbnailUrl get() = details?.thumbnailUrl ?: preview?.thumbnailUrl
    val durationSeconds get() = details?.durationSeconds ?: preview?.durationSeconds ?: 0

    /** The current video as a card's data (for the back stack). */
    fun asVideoItem(): VideoItem? {
        val url = url ?: return null
        val id = videoId ?: return null
        return VideoItem(
            url = url,
            id = id,
            title = title,
            thumbnailUrl = thumbnailUrl,
            channelName = channelName,
            channelUrl = details?.channelUrl,
            channelAvatarUrl = details?.channelAvatarUrl ?: preview?.channelAvatarUrl,
            viewCount = details?.viewCount ?: preview?.viewCount ?: -1,
            durationSeconds = durationSeconds,
            uploadedText = details?.uploadedText ?: preview?.uploadedText,
            isLive = details?.isLive ?: false,
        )
    }
}

/**
 * A caption track for the second subtitle line: one of the video's own tracks, or YouTube's
 * machine translation of one ([translated]).
 */
data class SecondCaption(val label: String, val languageTag: String, val url: String, val translated: Boolean)

/** Choices for the second subtitle line: every track, plus Thai and English translations when missing. */
fun PlaybackUiState.secondCaptionOptions(): List<SecondCaption> {
    if (captions.isEmpty()) return emptyList()
    val own = captions.map {
        SecondCaption(it.label, it.languageTag, xyz.jeng.jengtube.data.Transcripts.srv1Url(it.stream.content), translated = false)
    }
    val base = captions.firstOrNull { !it.autoGenerated } ?: captions.first()
    val translations = listOf("th" to "Thai", "en" to "English")
        .filter { (lang, _) -> captions.none { it.languageTag.startsWith(lang) && !it.autoGenerated } }
        .map { (lang, name) ->
            SecondCaption(
                xyz.jeng.jengtube.i18n.tr("%s (translated)", xyz.jeng.jengtube.i18n.tr(name)),
                lang,
                xyz.jeng.jengtube.data.Transcripts.srv1Url(base.stream.content, translateTo = lang),
                translated = true,
            )
        }
    return translations + own
}
