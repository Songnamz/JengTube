package xyz.jeng.jengtube.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import xyz.jeng.jengtube.MainActivity
import xyz.jeng.jengtube.appContainer

/**
 * Keeps playback alive in the background: media notification, lock-screen and headset controls.
 * The players belong to [PlaybackController]; this service publishes whichever one is active.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val playback = appContainer.playback
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_PLAYER)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Previous / next video in the main slots; -10 s / +10 s in the overflow.
        val previous = CommandButton.Builder(CommandButton.ICON_PREVIOUS)
            .setDisplayName("Previous")
            .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS)
            .setSlots(CommandButton.SLOT_BACK)
            .build()
        val next = CommandButton.Builder(CommandButton.ICON_NEXT)
            .setDisplayName("Next")
            .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT)
            .setSlots(CommandButton.SLOT_FORWARD)
            .build()
        val back10 = CommandButton.Builder(CommandButton.ICON_SKIP_BACK_10)
            .setDisplayName("Back 10 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        val forward10 = CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_10)
            .setDisplayName("Forward 10 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()

        // Placeholder player; attachSession() swaps in the queue-aware one right away.
        val newSession = MediaSession.Builder(this, playback.activePlayer)
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(listOf(previous, next, back10, forward10))
            .build()
        session = newSession
        // Without this the session is only registered when an outside controller connects,
        // so no notification / lock-screen controls would appear.
        addSession(newSession)
        playback.attachSession(newSession)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping JengTube away from recents stops playback, like closing the app.
        appContainer.playback.stop()
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        appContainer.playback.attachSession(null)
        session?.let {
            removeSession(it)
            it.release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        /** The service exists: starting it again is unnecessary (and refused from the background). */
        @Volatile
        var running = false
            private set
    }
}
