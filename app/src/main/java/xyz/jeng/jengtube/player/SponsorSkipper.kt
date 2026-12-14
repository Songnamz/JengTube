package xyz.jeng.jengtube.player

import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.sponsor.SkipSegment
import xyz.jeng.jengtube.sponsor.SponsorBlock

/**
 * SponsorBlock for the current video: loads its segments, skips the categories chosen in Settings
 * (with an Undo notice), and offers a Skip button for the others.
 */
class SponsorSkipper(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlaybackUiState>,
    private val activePlayer: () -> Player,
    private val sponsorBlock: () -> SponsorBlock,
) {
    var enabled = true
    var skipCategories: Set<String> = SponsorBlock.DEFAULT_SKIP

    private val skipped = HashSet<String>()
    private var noticeJob: Job? = null

    /** Checks a few times a second for as long as the app runs. */
    fun start() {
        scope.launch {
            while (isActive) {
                delay(300)
                check()
            }
        }
    }

    /** A new video: forget what was skipped and fetch its segments. */
    fun onNewVideo(videoId: String?) {
        skipped.clear()
        noticeJob?.cancel()
        if (videoId == null || !enabled) return
        scope.launch {
            val segments = try {
                sponsorBlock().segments(videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
            if (state.value.videoId == videoId) state.update { it.copy(segments = segments) }
        }
    }

    private fun check() {
        val s = state.value
        if (!s.hasVideo || s.loading || s.segments.isEmpty() || !enabled) {
            if (s.activeSegment != null) state.update { it.copy(activeSegment = null) }
            return
        }
        val p = activePlayer()
        val position = p.currentPosition
        val inside = s.segments.firstOrNull { position >= it.startMs && position < it.endMs - 300 }
        if (inside != null && p.isPlaying && inside.category in skipCategories && inside.uuid !in skipped) {
            skipped += inside.uuid
            p.seekTo(inside.endMs)
            state.update { it.copy(skipNotice = inside, activeSegment = null) }
            noticeJob?.cancel()
            noticeJob = scope.launch {
                delay(5_000)
                state.update { it.copy(skipNotice = null) }
            }
            return
        }
        val offer = inside?.takeIf { it.category !in skipCategories || it.uuid in skipped }
        if (offer != s.activeSegment) state.update { it.copy(activeSegment = offer) }
    }

    /** "Skip" button for a part that isn't skipped automatically. */
    fun skip(segment: SkipSegment) {
        skipped += segment.uuid
        activePlayer().seekTo(segment.endMs)
        state.update { it.copy(activeSegment = null) }
    }

    /** "Undo" after an automatic skip: back to where the part starts (it won't be skipped again). */
    fun undo() {
        val segment = state.value.skipNotice ?: return
        noticeJob?.cancel()
        activePlayer().seekTo(segment.startMs)
        state.update { it.copy(skipNotice = null) }
    }

    fun dismissNotice() {
        noticeJob?.cancel()
        state.update { it.copy(skipNotice = null) }
    }
}
