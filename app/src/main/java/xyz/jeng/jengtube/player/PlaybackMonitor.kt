package xyz.jeng.jengtube.player

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.player.web.WebPlayer

/** Playback meant to run but not running this long counts as a stall worth reporting. */
private const val STALL_SECONDS = 6

/** The web player loading this long while meant to play counts as stuck. */
const val WEB_STUCK_SECONDS = 20

/** Sooner when the page hasn't loaded any of the video at all: nothing is on its way (#51). */
const val WEB_EMPTY_STUCK_SECONDS = 12

/**
 * Checks playback once a second:
 * - phone calls: Android denies audio focus during a call, which keeps ExoPlayer paused even when
 *   you press play, so focus handling is turned off while a call is active;
 * - stalls: playback meant to run but not running gets logged and reported;
 * - a web page that never gets as far as a video calls [onWebStuck].
 */
class PlaybackMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val state: StateFlow<PlaybackUiState>,
    private val exo: ExoPlayer,
    private val web: () -> WebPlayer,
    private val activePlayer: () -> Player,
    private val diagnostics: PlaybackDiagnostics,
    private val onWebStuck: () -> Unit,
    /** Each second a video really plays (for watch-time stats). */
    private val onPlayingSecond: (PlaybackUiState) -> Unit = {},
) {
    /** Seconds in a row that playback was meant to run but didn't. */
    private var stalledSeconds = 0
    /** Seconds in a row that the web player was meant to play but stayed loading. */
    private var webStuckSeconds = 0
    /** The web page's position at the last check, to tell whether it moved. */
    private var lastWebPositionMs = -1L
    private var inCall = false
    private var tick = 0

    fun start() {
        scope.launch {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            while (isActive) {
                check(audioManager)
                delay(1_000)
            }
        }
    }

    /** A new video or engine: count from zero again. */
    fun resetWebStuck() {
        webStuckSeconds = 0
        lastWebPositionMs = -1
    }

    private fun check(audioManager: AudioManager) {
        val nowInCall = audioManager.mode == AudioManager.MODE_IN_CALL ||
            audioManager.mode == AudioManager.MODE_IN_COMMUNICATION
        val p = activePlayer()
        val s = state.value
        if (++tick % 5 == 0 && (inCall || p.playWhenReady)) {
            diagnostics.add(
                "app: mode=${audioManager.mode} web=${s.isWeb} playWhenReady=${p.playWhenReady} isPlaying=${p.isPlaying} state=${p.playbackState} suppressed=${p.playbackSuppressionReason}"
            )
        }
        if (s.hasVideo && !s.loading && p.isPlaying) onPlayingSecond(s)
        checkStall(s, p)
        checkWebStuck(s)
        if (nowInCall != inCall) onCallChanged(nowInCall, audioManager.mode)
    }

    private fun checkStall(s: PlaybackUiState, p: Player) {
        // Suppressed: another app has the sound for now (an alarm, a voice message). ExoPlayer waits
        // and carries on by itself when that ends, so it isn't a stall (#43).
        val stalled = s.hasVideo && !s.loading && s.error == null && p.playWhenReady && !p.isPlaying &&
            p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
        if (!stalled) {
            stalledSeconds = 0
            return
        }
        if (++stalledSeconds == STALL_SECONDS) {
            diagnostics.markProblem()
            val where = diagnostics.where(s)
            diagnostics.add("stalled: meant to play but not playing for $STALL_SECONDS s ($where, state=${p.playbackState})")
            // Saved once what follows has been recorded too, labelled with where it happened
            // (it used to wait for the next PiP exit and was reported as a PiP problem).
            diagnostics.saveSoon("stall-diagnostics") { "Playback stalled $where" }
        }
    }

    // The web page sometimes never gets as far as a video (seen: 70 s of loading until the user
    // minimized).
    // Counted while you want it to play and the page's position doesn't move, whatever the page says
    // about playing or pausing: a stuck page flipping between the two reset the count each time, so it
    // was never reloaded (#49).
    private fun checkWebStuck(s: PlaybackUiState) {
        if (!s.isWeb || !s.hasVideo || s.error != null) {
            webStuckSeconds = 0
            lastWebPositionMs = -1
            return
        }
        val w = web().player
        val position = w.pagePositionMs
        val moved = position != lastWebPositionMs
        lastWebPositionMs = position
        val stuck = w.wantsToPlay && !moved &&
            w.playbackState != Player.STATE_ENDED && w.playbackState != Player.STATE_IDLE
        if (stuck) {
            val limit = if (w.pageHasData) WEB_STUCK_SECONDS else WEB_EMPTY_STUCK_SECONDS
            if (++webStuckSeconds >= limit) {
                webStuckSeconds = 0
                onWebStuck()
            }
        } else {
            webStuckSeconds = 0
        }
    }

    private fun onCallChanged(nowInCall: Boolean, mode: Int) {
        inCall = nowInCall
        val isWeb = state.value.isWeb
        if (inCall) {
            diagnostics.add("call started (mode=$mode, web=$isWeb, playing=${activePlayer().isPlaying})")
            // Pause when the call starts (as usual); you can press play during the call.
            exo.pause()
            if (isWeb) web().player.pause()
        } else {
            diagnostics.add("call ended")
            diagnostics.save("call-diagnostics", "What happened to playback during the call")
        }
        exo.setAudioAttributes(exo.audioAttributes, /* handleAudioFocus = */ !inCall)
        // Web player: Android keeps pausing the page during a call; undo pauses you didn't make.
        web().keepPlaying = inCall
    }
}
