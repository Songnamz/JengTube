package xyz.jeng.jengtube.notifications

import xyz.jeng.jengtube.i18n.tr

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.jeng.jengtube.AppContainer
import xyz.jeng.jengtube.MainActivity
import xyz.jeng.jengtube.R
import xyz.jeng.jengtube.account.Channel
import xyz.jeng.jengtube.account.NotSignedInException
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.db.UploadNotification
import xyz.jeng.jengtube.extractor.DownloaderImpl
import java.util.concurrent.TimeUnit

/**
 * Finds new uploads from subscribed channels: stores them for the Notifications tab and posts
 * phone notifications. The first check only records what's there (as read), so you aren't
 * flooded with old videos.
 */
object UploadChecker {
    private const val CHANNEL_ID = "new_uploads"
    private const val WORK_NAME = "new-uploads"
    private const val GROUP = "xyz.jeng.jengtube.NEW_UPLOADS"
    private const val SUMMARY_ID = 1
    private val RECENT_MS = TimeUnit.DAYS.toMillis(3)
    private val KEEP_MS = TimeUnit.DAYS.toMillis(30)
    private val lock = Mutex()

    /** Every ~2 hours while online and signed in. Safe to call often. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<Worker>(2, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    /** Returns how many new uploads were found. */
    suspend fun check(context: Context, notify: Boolean): Int = lock.withLock {
        val container = context.appContainer
        if (!container.settings.isGoogleSignedIn()) return 0
        val dao = container.uploadNotifications
        val api = container.account.api

        val channels = api.subscriptions()
        val now = System.currentTimeMillis()
        val recent = newest(container, channels).filter { now - it.publishedAt < RECENT_MS }
        if (recent.isEmpty()) return 0

        val firstRun = !container.settings.uploadsChecked()
        val known = dao.existing(recent.map { it.videoId }).toSet()
        val fresh = recent.filter { it.videoId !in known }.map { it.copy(read = firstRun) }
        dao.insertAll(fresh)
        dao.deleteOlderThan(now - KEEP_MS)
        container.settings.setUploadsChecked()
        if (!firstRun && notify) post(context, fresh)
        if (firstRun) 0 else fresh.size
    }

    /** Each channel's newest videos: from the free RSS feeds, or the Data API when those don't answer. */
    private suspend fun newest(container: AppContainer, channels: List<Channel>): List<UploadNotification> {
        val feeds = UploadFeed.fetch(DownloaderImpl.getInstance().client, channels.map { it.id })
        val uploads = if (feeds != null) {
            channels.flatMap { c ->
                feeds[c.id].orEmpty().take(3).map {
                    UploadNotification(it.videoId, it.title, c.title, c.avatarUrl, it.thumbnailUrl, it.publishedAt, read = false)
                }
            }
        } else {
            container.account.api.feedDated(channels, perChannel = 3).map {
                UploadNotification(
                    it.item.id, it.item.title, it.item.channelName, it.item.channelAvatarUrl, it.item.thumbnailUrl,
                    it.publishedAt.toEpochMilli(), read = false,
                )
            }
        }
        return uploads.sortedByDescending { it.publishedAt }.distinctBy { it.videoId }
    }

    private fun post(context: Context, uploads: List<UploadNotification>) {
        if (uploads.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        createChannel(context)
        val manager = NotificationManagerCompat.from(context)
        uploads.take(10).forEach { upload ->
            val open = Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse(upload.url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = PendingIntent.getActivity(
                context, upload.videoId.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(upload.channelName)
                .setContentText(upload.title)
                .setStyle(NotificationCompat.BigTextStyle().bigText(upload.title))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setGroup(GROUP)
                .setWhen(upload.publishedAt)
                .setShowWhen(true)
                .build()
            runCatching { manager.notify(upload.videoId.hashCode(), notification) }
        }
        if (uploads.size > 1) {
            val summary = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("%d new videos", uploads.size))
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(SUMMARY_ID, summary) }
        }
    }

    private fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, tr("New videos"), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = tr("New uploads from channels you subscribe to")
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result = try {
            check(applicationContext, notify = true)
            Result.success()
        } catch (_: NotSignedInException) {
            Result.success() // signed out or consent expired: nothing to do until next sign-in
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
