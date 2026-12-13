package xyz.jeng.jengtube.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import xyz.jeng.jengtube.appContainer

/** Keeps the app alive while [Downloads] works, with the progress notification. */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val downloads = applicationContext.appContainer.downloads
        ServiceCompat.startForeground(
            this,
            Downloads.NOTIFICATION_ID,
            downloads.progressNotification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        // Downloads stops this service when its queue is empty.
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limits data-sync services to 6 hours a day.
        stopSelf()
    }
}
