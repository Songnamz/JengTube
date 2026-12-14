package xyz.jeng.jengtube

import android.content.Context
import xyz.jeng.jengtube.data.YoutubeRepository
import xyz.jeng.jengtube.data.db.AppDatabase
import xyz.jeng.jengtube.data.settings.SettingsRepository

/** Tiny manual dependency container: one instance of each shared object for the whole app. */
class AppContainer(context: Context) {
    val database: AppDatabase = AppDatabase.create(context)
    val settings = SettingsRepository(context)
    val youtube = YoutubeRepository()
    val homeCache = xyz.jeng.jengtube.data.HomeCache(context.filesDir)
    val feedFilter = xyz.jeng.jengtube.data.FeedFilter(context.applicationContext)
    val channelGroups = xyz.jeng.jengtube.data.ChannelGroups(context.applicationContext)
    val watchTime = xyz.jeng.jengtube.data.WatchTime(context.applicationContext)
    val backup = xyz.jeng.jengtube.data.Backup(context.applicationContext, database, settings, feedFilter, channelGroups, watchTime)
    val errorLog = database.errorLogDao()
    val watchHistory = database.watchHistoryDao()
    val watchProgress = xyz.jeng.jengtube.data.WatchProgress(watchHistory)
    val searchHistory = database.searchHistoryDao()
    val fallbackVideos = database.fallbackVideoDao()
    val uploadNotifications = database.uploadNotificationDao()
    val account = xyz.jeng.jengtube.account.GoogleAccount(context.applicationContext, settings)
    val avatars = xyz.jeng.jengtube.data.AvatarResolver(youtube, account)
    val videoStats = xyz.jeng.jengtube.data.VideoStatsResolver(account)
    val updater = xyz.jeng.jengtube.update.Updater(context.applicationContext)
    val downloads = xyz.jeng.jengtube.download.Downloads(context.applicationContext, youtube, database.downloadDao(), errorLog)
    val sponsorBlock by lazy { xyz.jeng.jengtube.sponsor.SponsorBlock(xyz.jeng.jengtube.extractor.DownloaderImpl.getInstance().client) }
    val errorReporter = xyz.jeng.jengtube.report.ErrorReporter(
        context.applicationContext, errorLog, settings, { xyz.jeng.jengtube.extractor.DownloaderImpl.getInstance().client },
    )
    val playback = xyz.jeng.jengtube.player.PlaybackController(
        context.applicationContext, youtube, settings, watchHistory, errorLog, fallbackVideos, downloads, { sponsorBlock }, watchTime,
    ).also { it.allows = feedFilter::allows }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as JengTubeApp).container
