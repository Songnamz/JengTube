package xyz.jeng.jengtube

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import kotlinx.coroutines.launch
import xyz.jeng.jengtube.data.settings.AppSettings
import xyz.jeng.jengtube.data.YoutubeLink
import xyz.jeng.jengtube.ui.JengTubeRoot
import xyz.jeng.jengtube.ui.theme.JengTubeTheme

class MainActivity : ComponentActivity() {

    private val playback get() = appContainer.playback
    private var inPip by mutableStateOf(false)
    private var settings = AppSettings()
    /** A channel or playlist link to open, until the screens have opened it. */
    private var pendingLink by mutableStateOf<YoutubeLink?>(null)

    // Google's account picker / consent screen for signing in.
    private val googleConsent =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            appContainer.account.onConsentResult(result.data)
        }

    // System account picker (choose or add a Google account).
    private val accountPicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) appContainer.account.onAccountPicked(result.data)
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional */ }

    private val pipListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_VIDEO_SIZE_CHANGED)) updatePipParams()
            if (events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                )
            ) updateKeepScreenOn()
        }
    }

    /**
     * Keeps the screen on (no dimming, no sleep) while a video plays or is loading to play.
     * Pausing, ending or closing the video lets the phone's normal screen timeout apply again.
     * The power button still turns the screen off.
     */
    private fun updateKeepScreenOn() {
        val p = playback.activePlayer
        val playing = playback.state.value.hasVideo && p.playWhenReady &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
        if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onResume() {
        super.onResume()
        appContainer.updater.onReturnedToApp()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always light status/navigation bar icons: the app is always dark, even if the phone isn't.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        addOnPictureInPictureModeChangedListener { info ->
            inPip = info.isInPictureInPictureMode
            playback.onWindowChanged(if (inPip) "entered PiP" else "left PiP")
            // The PiP window was closed with its X button: stop the audio too.
            if (!inPip && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) playback.activePlayer.pause()
        }

        setContent {
            JengTubeTheme {
                // The Surface gives all text the theme's light content color (was black outside Scaffolds).
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    JengTubeRoot(inPictureInPicture = inPip, link = pendingLink, onLinkOpened = { pendingLink = null })
                    if (!inPip) xyz.jeng.jengtube.update.UpdateDialog(appContainer.updater)
                }
            }
        }

        lifecycleScope.launch { appContainer.settings.settings.collect { settings = it; updatePipParams() } }
        lifecycleScope.launch { playback.state.collect { updatePipParams(); updateKeepScreenOn() } }
        playback.player.addListener(pipListener)
        playback.web.player.addListener(pipListener)

        askNotificationPermission()
        appContainer.account.launcher = { request -> googleConsent.launch(request) }
        appContainer.account.pickerLauncher = { intent -> accountPicker.launch(intent) }
        if (savedInstanceState == null) {
            handleIntent(intent)
            appContainer.updater.check(silent = true)
            appContainer.account.restore()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val url = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { Regex("https?://\\S+").find(it)?.value }
            ACTION_OPEN_PLAYER -> {
                if (playback.state.value.hasVideo) playback.setExpanded(true)
                null
            }
            else -> null
        }
        when (val link = url?.let { YoutubeLink.of(it) }) {
            is YoutubeLink.Video -> playback.play(link.url)
            null -> {}
            else -> pendingLink = link
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun shouldAutoPip(): Boolean {
        val s = playback.state.value
        return settings.autoPip && s.hasVideo && s.expanded && playback.activePlayer.isPlaying
    }

    private fun pipParams(): PictureInPictureParams {
        val size = playback.player.videoSize
        var ratio = if (!playback.state.value.isWeb && size.width > 0 && size.height > 0) {
            Rational(size.width, size.height)
        } else {
            Rational(16, 9)
        }
        // Android only accepts ratios between 1:2.39 and 2.39:1.
        if (ratio.toFloat() > 2.39f) ratio = Rational(239, 100)
        if (ratio.toFloat() < 1 / 2.39f) ratio = Rational(100, 239)
        val builder = PictureInPictureParams.Builder().setAspectRatio(ratio)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setAutoEnterEnabled(shouldAutoPip())
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updatePipParams() {
        try {
            setPictureInPictureParams(pipParams())
        } catch (_: Exception) {
            // Some devices disable PiP entirely.
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters PiP automatically via setAutoEnterEnabled.
        if (Build.VERSION.SDK_INT < 31 && shouldAutoPip()) {
            try {
                enterPictureInPictureMode(pipParams())
            } catch (_: Exception) {
            }
        }
    }

    override fun onStop() {
        super.onStop()
        playback.savePosition()
        if (!settings.backgroundPlay && !isInPictureInPictureMode && !isChangingConfigurations) {
            playback.activePlayer.pause()
        } else {
            playback.onWindowChanged("app went to background")
        }
    }

    override fun onStart() {
        super.onStart()
        playback.onWindowChanged("app came to foreground")
    }

    override fun onDestroy() {
        playback.player.removeListener(pipListener)
        playback.web.player.removeListener(pipListener)
        super.onDestroy()
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "xyz.jeng.jengtube.OPEN_PLAYER"
    }
}
