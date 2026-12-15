package xyz.jeng.jengtube.player

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.data.WatchHistory
import xyz.jeng.jengtube.data.db.WatchHistoryEntry

/** Watch history and where each video should start: a shared link's time, else where you left off. */
class ResumePositions(
    private val scope: CoroutineScope,
    private val watchHistory: WatchHistory,
) {
    /** The account the current video was recorded for: switching accounts meanwhile doesn't move it. */
    private var account: String? = null

    /** The time a shared link asks to start at (…?t=1m30s), for the video now opening. */
    var linkStartMs: Long? = null

    suspend fun startAt(videoId: String?, durationSeconds: Long, isLive: Boolean): Long {
        if (videoId == null || isLive) return 0L
        linkStartMs?.let { return it }
        val pos = watchHistory.get(videoId)?.positionMs ?: return 0L
        val tooCloseToEnd = durationSeconds > 0 && pos > durationSeconds * 1000 - 15_000
        return if (pos > 10_000 && !tooCloseToEnd) pos else 0L
    }

    suspend fun record(state: PlaybackUiState, videoId: String?, url: String, positionMs: Long) {
        videoId ?: return
        account = watchHistory.record(
            WatchHistoryEntry(
                videoId = videoId,
                url = url,
                title = state.title.ifEmpty { url },
                channelName = state.channelName,
                thumbnailUrl = state.thumbnailUrl,
                durationSeconds = state.durationSeconds,
                positionMs = positionMs,
                watchedAt = System.currentTimeMillis(),
            )
        )
    }

    /**
     * Saves where [player] is in the current video. A finished video keeps its full length as the
     * position: the thumbnail shows it as watched, and playing it again still starts from the
     * beginning (too close to the end to resume).
     */
    fun save(state: PlaybackUiState, player: Player, finished: Boolean) {
        val videoId = state.videoId ?: return
        if (state.loading) return
        val position = if (finished) player.duration.takeIf { it > 0 } ?: 0L else player.currentPosition
        val watchedBy = account ?: return
        scope.launch { watchHistory.updatePosition(watchedBy, videoId, position) }
    }
}
