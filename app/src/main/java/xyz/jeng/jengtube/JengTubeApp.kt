package xyz.jeng.jengtube

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import xyz.jeng.jengtube.extractor.DownloaderImpl
import xyz.jeng.jengtube.extractor.potoken.PoTokenProviderImpl
import java.util.Locale

class JengTubeApp : Application(), SingletonImageLoader.Factory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        // A crash is saved and sent as an error report on the next start.
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            xyz.jeng.jengtube.report.ErrorReporter.recordCrash(this, error)
            previousHandler?.uncaughtException(thread, error)
        }
        xyz.jeng.jengtube.i18n.I18n.init(this)

        val downloader = DownloaderImpl.init()
        val locale = Locale.getDefault()
        val country = locale.country.takeIf { it.length == 2 } ?: "TH"
        NewPipe.init(downloader, Localization.fromLocale(locale), ContentCountry(country))
        // YouTube requires BotGuard integrity tokens; this generates them in a hidden WebView.
        YoutubeStreamExtractor.setPoTokenProvider(PoTokenProviderImpl)
        // Mixes ("Up next" in the web player, "For you") need YouTube's cookie consent in some countries.
        org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.setConsentAccepted(true)

        container = AppContainer(this)
        container.errorReporter.start()
        // Channel pictures saved on the phone (small file; read off the main thread).
        Thread { xyz.jeng.jengtube.data.AvatarCache.attach(filesDir) }.start()
        // The first video after launch used to wait while YouTube's integrity check (BotGuard)
        // started in a hidden WebView. Start it now, once the first screen is up, so it's ready.
        Thread {
            Thread.sleep(3_000)
            runCatching { PoTokenProviderImpl.getWebClientPoToken(WARM_UP_VIDEO_ID) }
        }.start()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { DownloaderImpl.getInstance().client }))
            }
            .crossfade(true)
            .build()

    companion object {
        /** Any video id: the token minted for it is thrown away. */
        private const val WARM_UP_VIDEO_ID = "jNQXAC9IVRw"

        lateinit var instance: JengTubeApp
            private set
    }
}
