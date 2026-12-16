package xyz.jeng.jengtube.player

import xyz.jeng.jengtube.data.VideoItem

/**
 * What was played before in this session: the videos "Previous" goes back to, and the recent ids
 * autoplay avoids so it doesn't go round in circles.
 */
class PlayHistory {
    private val backStack = ArrayDeque<VideoItem>()
    private val recentIds = ArrayDeque<String>()

    /** Kept out of autoplay: videos marked "Not interested" and channels you don't want (set by AppContainer). */
    var allows: (VideoItem) -> Boolean = { true }

    val hasPrevious get() = backStack.isNotEmpty()

    fun push(item: VideoItem) {
        backStack.addLast(item)
        while (backStack.size > 50) backStack.removeFirst()
    }

    fun popPrevious(): VideoItem? = backStack.removeLastOrNull()

    fun markPlayed(videoId: String) {
        recentIds.remove(videoId)
        recentIds.addLast(videoId)
        while (recentIds.size > 40) recentIds.removeFirst()
    }

    /** The first queued video, else the next one in the playlist, else the first allowed related video that wasn't played recently. */
    fun upNext(state: PlaybackUiState): VideoItem? {
        val related = state.details?.related.orEmpty().filter(allows)
        return state.queue.firstOrNull()
            ?: state.playlist?.next
            ?: related.firstOrNull { it.id !in recentIds && !it.isLive }
            ?: related.firstOrNull { !it.isLive }
    }
}
