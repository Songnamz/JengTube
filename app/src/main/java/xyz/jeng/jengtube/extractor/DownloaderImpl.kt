package xyz.jeng.jengtube.extractor

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.util.concurrent.TimeUnit

/** OkHttp-backed downloader used by NewPipeExtractor (port of NewPipe's DownloaderImpl). */
class DownloaderImpl private constructor(val client: OkHttpClient) : Downloader() {

    /**
     * YouTube's API now and then answers with a web page (or a server error) instead of data. Asking
     * again a moment later usually works; giving up right away sent the video to the web player (#42).
     */
    override fun execute(request: Request): Response {
        for (pause in API_RETRY_DELAYS_MS) {
            val response = executeOnce(request)
            if (!isApiHiccup(request, response)) return response
            Thread.sleep(pause)
        }
        return executeOnce(request)
    }

    /** Refusals (4xx) don't count: repeating those only makes YouTube block the phone for longer. */
    private fun isApiHiccup(request: Request, response: Response): Boolean {
        if (!request.url().contains("/youtubei/v1/") || response.responseCode() in 400..499) return false
        return response.responseCode() >= 500 ||
            response.getHeader("Content-Type").orEmpty().contains("text/html", ignoreCase = true)
    }

    private fun executeOnce(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
        val builder = okhttp3.Request.Builder()
            .method(request.httpMethod(), body)
            .url(request.url())
            .addHeader("User-Agent", USER_AGENT)

        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            }
            val responseBody = response.body.string()
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                responseBody,
                response.request.url.toString(),
            )
        }
    }

    companion object {
        private val API_RETRY_DELAYS_MS = longArrayOf(700, 2_000)

        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

        @Volatile
        private var instance: DownloaderImpl? = null

        fun init(): DownloaderImpl {
            val created = DownloaderImpl(
                OkHttpClient.Builder()
                    .readTimeout(30, TimeUnit.SECONDS)
                    // OkHttp allows only 5 parallel requests per host by default; Home loads 8 mixes
                    // and the subscription feed many playlists from the same hosts at once.
                    .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 16 })
                    .build()
            )
            instance = created
            return created
        }

        @JvmStatic
        fun getInstance(): DownloaderImpl = checkNotNull(instance) { "DownloaderImpl not initialised" }
    }
}
