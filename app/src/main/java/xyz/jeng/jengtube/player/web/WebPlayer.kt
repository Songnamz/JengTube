package xyz.jeng.jengtube.player.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/**
 * Fallback player: the real m.youtube.com watch page in an app-owned WebView, trimmed down to
 * the video by [WebPlayerScript]. The WebView outlives screens so playback survives navigation,
 * the screen turning off and picture-in-picture. Never opens an external browser.
 */
class WebPlayer(
    private val context: Context,
    /** The page moved on to a different video by itself (YouTube autoplay). */
    private val onPageVideoChanged: () -> Unit,
    /** Diagnostics from the page (e.g. playback stuck paused during a call), for the error log. */
    private val onDebug: (String) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var documentStartSupported = false
    private var loadedVideoId: String? = null
    private var loadedAt = 0L
    private var movedOnReported = false

    /** The page's video title (from document.title), for videos NewPipe can't read. */
    @Volatile
    var pageTitle: String? = null
        private set

    /** During a phone call: undo pauses the user didn't make (Android keeps pausing the page). */
    var keepPlaying = false
        set(value) {
            field = value
            webView?.evaluateJavascript("window.jt && jt.keep($value)", null)
        }

    /** Repeat the current video in the page. */
    var loop = false
        set(value) {
            field = value
            webView?.evaluateJavascript("window.jt && jt.loop($value)", null)
        }

    // Chromium slows page timers to about once a minute in the background, so the app drives
    // the page script itself: state updates, auto-next and play retries keep working.
    private val ticker = object : Runnable {
        override fun run() {
            webView?.takeIf { loadedVideoId != null }
                ?.evaluateJavascript("window.jt && (jt.keep($keepPlaying), jt.loop($loop), jt.tick())", null)
            main.postDelayed(this, 1_000)
        }
    }

    val player = WebViewPlayer(Looper.getMainLooper()) { js -> webView?.evaluateJavascript(js, null) }

    /** The single WebView, created on first use. Detach it from any old parent before adding it. */
    fun view(): WebView = webView ?: create().also { webView = it }

    fun load(videoId: String, startSeconds: Long, metadata: MediaMetadata) {
        loadedVideoId = videoId
        loadedAt = android.os.SystemClock.elapsedRealtime()
        movedOnReported = false
        pageTitle = null
        player.setMedia(MediaItem.Builder().setMediaId(videoId).setMediaMetadata(metadata).build())
        val start = if (startSeconds > 0) "&t=${startSeconds}s" else ""
        view().loadUrl("https://m.youtube.com/watch?v=$videoId$start")
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, 1_000)
    }

    /** The app window changed (minimize, PiP, background): undo pauses that follow for a few seconds. */
    fun holdPlaying(ms: Long = 4_000) {
        webView?.evaluateJavascript("window.jt && jt.hold($ms)", null)
    }

    fun stop() {
        loadedVideoId = null
        main.removeCallbacks(ticker)
        player.setMedia(null)
        webView?.let {
            it.evaluateJavascript("window.jt && jt.pause()", null)
            it.loadUrl("about:blank")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): WebView = AlwaysVisibleWebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        // Keep the page's renderer process at full priority while the app is in the background,
        // so playback doesn't stutter there.
        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        // Look like mobile Chrome rather than an embedded WebView.
        settings.userAgentString = settings.userAgentString
            .replace("; wv", "")
            .replace(Regex("Version/\\d+\\.\\d+ "), "")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        addJavascriptInterface(Bridge(), "JengBridge")

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                this,
                WebPlayerScript.SOURCE,
                setOf("https://m.youtube.com", "https://www.youtube.com"),
            )
            documentStartSupported = true
        }

        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!documentStartSupported) view.evaluateJavascript(WebPlayerScript.SOURCE, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(WebPlayerScript.SOURCE, null)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                return if (WebPlayerScript.isBlocked(url.host, url.path)) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host.orEmpty()
                val allowed = host.endsWith("youtube.com") || host.endsWith("youtu.be") ||
                    host.endsWith("google.com") || host.endsWith("gstatic.com")
                // Anything else (app-store prompts, external links) is simply ignored.
                return !allowed
            }
        }
        webChromeClient = WebChromeClient()
    }

    private fun checkMovedOn(url: String?, ad: Boolean) {
        val expected = loadedVideoId ?: return
        if (ad || movedOnReported) return
        // Ignore the old page still reporting while the new one loads.
        if (android.os.SystemClock.elapsedRealtime() - loadedAt < 4_000) return
        // "about:blank" and other opaque URIs have no query: getQueryParameter throws on them.
        val pageId = url?.let { android.net.Uri.parse(it) }
            ?.takeIf { it.isHierarchical }
            ?.let { runCatching { it.getQueryParameter("v") }.getOrNull() }
            ?: return
        if (pageId != expected) {
            movedOnReported = true
            onPageVideoChanged()
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onTitle(title: String) {
            pageTitle = title
        }

        @JavascriptInterface
        fun onDebug(message: String) {
            main.post { this@WebPlayer.onDebug(message) }
        }

        @JavascriptInterface
        fun onState(
            paused: Boolean, position: Double, duration: Double, ended: Boolean, buffering: Boolean, ad: Boolean,
            url: String?, userPaused: Boolean, readyState: Int,
        ) {
            main.post {
                checkMovedOn(url, ad)
                // During an ad, report "buffering" so the notification doesn't show the ad's timeline.
                player.onPageState(
                    paused, if (ad) 0.0 else position, if (ad) -1.0 else duration, ended && !ad, buffering || ad, userPaused, readyState,
                )
            }
        }
    }
}

/**
 * A WebView that never tells Chromium its window is hidden or unfocused. When Chromium thinks
 * it's in the background it throttles the page, and it asks Android for audio focus before
 * playing and pauses if that's refused, which Android always does during a phone call. That's
 * why the web player paused in the background and in PiP during calls, and lagged in the background.
 */
private class AlwaysVisibleWebView(context: Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        // Android reports GONE for a stopped activity too (app in the background, screen off), not only
        // when the view is torn down (that comes as a detach). Passing it on let Chromium treat the page
        // as hidden, and it then paused the video each time it had to load more, so the web player stuck
        // in the background (#44, #49). Only a view that's no longer attached passes it on.
        super.onWindowVisibilityChanged(if (isAttachedToWindow) android.view.View.VISIBLE else visibility)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(true)
    }
}
