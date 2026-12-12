package xyz.jeng.jengtube.extractor.potoken

class PoTokenException(message: String) : Exception(message)

// to be thrown if the WebView provided by the system is broken
class BadWebViewException(message: String) : Exception(message)

fun buildExceptionForJsError(error: String): Exception {
    return if (error.contains("SyntaxError")) {
        BadWebViewException(error)
    } else {
        PoTokenException(error)
    }
}

/** Same check NewPipe uses: a device without a working WebView throws when touching CookieManager. */
fun supportsWebView(): Boolean = try {
    android.webkit.CookieManager.getInstance()
    true
} catch (_: Throwable) {
    false
}
