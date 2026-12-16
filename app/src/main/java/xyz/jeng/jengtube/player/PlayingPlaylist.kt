package xyz.jeng.jengtube.player

import org.schabi.newpipe.extractor.Page
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.isMixId

/**
 * The playlist, album or mix being played, and where in it we are. Like on YouTube, next and
 * previous move through it, and tapping a video outside it leaves it.
 */
data class PlayingPlaylist(
    val id: String,
    val title: String,
    /** In playing order (mixed up when [shuffled]). */
    val items: List<VideoItem>,
    val index: Int = 0,
    /** In the playlist's own order, to go back to when shuffle is turned off. */
    val ordered: List<VideoItem> = items,
    val shuffled: Boolean = false,
    /** Start again from the top after the last video. */
    val loop: Boolean = false,
    /** Where the rest of the list is, if it isn't all here yet. Mixes never end. */
    val more: Page? = null,
    /** The video a mix was made from. */
    val seedId: String? = null,
    /** Only the first video is known; the list is on its way. */
    val loading: Boolean = false,
    /** YouTube has no mix for this video. */
    val failed: Boolean = false,
) {
    val isMix get() = isMixId(id)
    val current: VideoItem? get() = items.getOrNull(index)
    val next: VideoItem? get() = items.getOrNull(index + 1) ?: items.firstOrNull()?.takeIf { loop && items.size > 1 }
    val previous: VideoItem? get() = items.getOrNull(index - 1)

    /** Close enough to the end to fetch more. */
    val runningOut get() = more != null && index >= items.size - 5

    fun has(videoId: String?) = items.any { it.id == videoId }

    /** Moves to [videoId]; stays where it is for a video from outside the list (one from the queue). */
    fun at(videoId: String?): PlayingPlaylist {
        val to = items.indexOfFirst { it.id == videoId }
        return if (to < 0) this else copy(index = to)
    }

    /** Shuffling keeps the current video and mixes up the others behind it. */
    fun withShuffle(on: Boolean): PlayingPlaylist {
        val now = current ?: return copy(shuffled = on)
        val list = if (on) listOf(now) + ordered.filter { it.id != now.id }.shuffled() else ordered
        return copy(items = list, shuffled = on).at(now.id)
    }

    /** The list has arrived: it takes the place of the single video shown so far. */
    fun loaded(title: String, videos: List<VideoItem>, more: Page?): PlayingPlaylist {
        val now = current
        val known = videos.distinctBy { it.id }
        val list = if (now == null || known.any { it.id == now.id }) known else listOf(now) + known
        val full = copy(
            title = title.ifBlank { this.title }, items = list, ordered = list, shuffled = false,
            more = more, loading = false, failed = false,
        ).at(now?.id)
        return if (shuffled) full.withShuffle(true) else full
    }

    /** More of the list, put at the end. Nothing new means the end was reached. */
    fun extended(videos: List<VideoItem>, more: Page?): PlayingPlaylist {
        val known = items.mapTo(HashSet()) { it.id }
        val fresh = videos.filter { known.add(it.id) }
        return copy(
            items = items + if (shuffled) fresh.shuffled() else fresh,
            ordered = ordered + fresh,
            more = more.takeIf { fresh.isNotEmpty() },
        )
    }

    companion object {
        /** [startId]: the video to begin with; the first one, or any when shuffled, if null. */
        fun of(id: String, title: String, videos: List<VideoItem>, startId: String?, shuffle: Boolean, more: Page? = null): PlayingPlaylist? {
            val list = videos.distinctBy { it.id }
            if (list.isEmpty()) return null
            val start = startId ?: (if (shuffle) list.random() else list.first()).id
            val playlist = PlayingPlaylist(id, title, list, more = more).at(start)
            return if (shuffle) playlist.withShuffle(true) else playlist
        }
    }
}
