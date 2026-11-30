package io.github.berusella.wesearch.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.berusella.wesearch.R
import io.github.berusella.wesearch.WeApp
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.steam.ForegroundStatus
import io.github.berusella.wesearch.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process in the foreground while a password sign-in or a download runs, so
 * Android doesn't kill it or cut its network while the user is in the Steam app approving
 * the sign-in, or has the screen off. The work itself runs in the app graph (SteamConnection,
 * SingleDownload); this service only mirrors [io.github.berusella.wesearch.AppGraph.foreground]
 * into a notification (with Cancel) and
 * stops itself when that becomes null.
 */
class SteamService : Service() {
    private val scope = MainScope()
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = (application as WeApp).graph
        if (intent?.action == ACTION_CANCEL) {
            AppLog.i("Cancel tapped in the notification")
            repo.cancelAll()
        }
        // startForeground must be called for every startForegroundService, even if the work
        // already finished; the watcher below then stops the service right away.
        val status = repo.foreground.value ?: ForegroundStatus("WE Search", "Finishing", null)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, build(status), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            // e.g. Android 12+ refusing a start from the background; the work goes on without it.
            AppLog.e("Could not enter the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (watcher == null) {
            watcher = scope.launch {
                repo.foreground.collect { st ->
                    if (st == null) {
                        ServiceCompat.stopForeground(this@SteamService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else if (canNotify()) {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(st))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15+ limits dataSync services to 6 hours a day; stop cleanly if we ever hit it. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.i("Foreground service time limit reached; cancelling")
        (application as WeApp).graph.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun build(st: ForegroundStatus): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, SteamService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, WeApp.CHANNEL_WORK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(st.title)
            .setContentText(st.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Cancel", cancel)
        if (st.fraction != null) b.setProgress(1000, (st.fraction * 1000).toInt(), false) else b.setProgress(0, 0, true)
        return b.build()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val ACTION_CANCEL = "io.github.berusella.wesearch.CANCEL"
    }
}
