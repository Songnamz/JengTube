package xyz.jeng.jengtube.player

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Wraps a single-video player for the MediaSession and adds "previous" / "next", so the
 * notification, lock screen and headset buttons can move through JengTube's own queue.
 *
 * Between two videos the wrapped player is empty while the next one's streams are fetched. Media3
 * takes an empty player as "finished" and ends the foreground service. In the background it can't
 * be started again, and Android 15 then blocks the app's internet, so the next video never loaded
 * (#28, #30). [hold] shows the next video as loading until it's really in the player.
 */
class QueuePlayer(
    player: Player,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
) : ForwardingSimpleBasePlayer(player) {

    private var held: MediaItem? = null
    private var heldPlaying = true

    /** Whether the video should play once it's ready: pausing also works while it's still loading. */
    val wantsToPlay: Boolean get() = if (held != null) heldPlaying else player.playWhenReady

    /** Shows [item] as loading, whatever the wrapped player does, until [releaseHold]. */
    fun hold(item: MediaItem, playing: Boolean) {
        held = item
        heldPlaying = playing
        invalidateState()
    }

    fun releaseHold() {
        if (held == null) return
        held = null
        invalidateState()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        heldPlaying = playWhenReady
        return super.handleSetPlayWhenReady(playWhenReady)
    }

    override fun getState(): State {
        val state = held?.let { loadingState(super.getState(), it) } ?: super.getState()
        val commands = state.availableCommands.buildUpon()
            .addAll(
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
            .build()
        return state.buildUpon().setAvailableCommands(commands).build()
    }

    private fun loadingState(state: State, item: MediaItem): State =
        state.buildUpon()
            .setPlayerError(null)
            .setPlaybackState(STATE_BUFFERING)
            .setPlayWhenReady(heldPlaying, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaylist(
                listOf(
                    MediaItemData.Builder("loading:${item.mediaId}")
                        .setMediaItem(item)
                        .setMediaMetadata(item.mediaMetadata)
                        .build()
                )
            )
            .setCurrentMediaItemIndex(0)
            .setContentPositionMs(PositionSupplier.getConstant(0))
            .setContentBufferedPositionMs(PositionSupplier.getConstant(0))
            .setTotalBufferedDurationMs(PositionSupplier.getConstant(0))
            .build()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> onNext()
            // Like every music app: "previous" restarts the video unless it just started.
            COMMAND_SEEK_TO_PREVIOUS -> if (player.currentPosition > 3_000) player.seekTo(0) else onPrevious()
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> onPrevious()
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }
}
