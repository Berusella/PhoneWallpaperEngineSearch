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
 * Keeps the process in the foreground while the download queue has work or a password sign-in
 * waits for the user, so Android doesn't kill it or cut its network while the user is in the
 * Steam app or has the screen off. The work itself runs in the app graph (SteamConnection,
 * DownloadQueue); this service only mirrors [io.github.berusella.wesearch.AppGraph.foreground]
 * into one notification ("Downloading 2 of 5", the title and percentage, Cancel all and Open)
 * and stops itself when that becomes null.
 */
class SteamService : Service() {
    private val scope = MainScope()
    private var watcher: Job? = null

    /** The newest start request; stopSelf(startId) leaves the service running when a newer one came in. */
    @Volatile private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = (application as WeApp).graph
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            // Only what the notification was about when it was tapped: Cancel on "Signing in" must not
            // also cancel queued downloads or a conversion (review 1, A-1).
            val kind = intent.getStringExtra(EXTRA_KIND)?.let { k -> ForegroundStatus.Kind.entries.firstOrNull { it.name == k } }
                ?: repo.foreground.value?.kind
            AppLog.i("Cancel tapped in the notification (${kind?.name?.lowercase() ?: "nothing to cancel"})")
            if (kind != null) repo.cancelFromNotification(kind)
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
                        // A short job (a small conversion) can end and another start in quick succession:
                        // stopSelf() would also drop a start request still on its way, and Android then
                        // kills the app because that request never reached startForeground. Stop only
                        // when no newer request came in.
                        ServiceCompat.stopForeground(this@SteamService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf(lastStartId)
                    } else if (canNotify()) {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(st))
                    }
                }
            }
        }
        // The watcher only reacts to changes: if the work ended before this (newer) request arrived, its
        // stopSelf was refused and nothing would ever stop the "Finishing" notification (review 1, A-6).
        if (repo.foreground.value == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    /**
     * Android 15+ limits dataSync services to 6 hours a day. Running downloads go back to the
     * front of the queue (saved in jobs.json) and resume when the app is opened again.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.i("Foreground service time limit reached; stopping downloads until the app is opened again")
        val graph = (application as WeApp).graph
        graph.queue.suspendAll()
        graph.connection.cancelSignIn()
        stopSelf()
    }

    /** Swiped away from Recents: the process usually keeps running; if Android kills it, jobs.json has every job. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        AppLog.i("App removed from Recents; the download queue is saved and continues while Android lets it")
        (application as WeApp).graph.queue.saveNow()
        super.onTaskRemoved(rootIntent)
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
            Intent(this, SteamService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_KIND, st.kind.name),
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
            .addAction(0, if (st.downloads) "Cancel all" else "Cancel", cancel)
            .addAction(0, "Open", open)
        if (st.fraction != null) b.setProgress(1000, (st.fraction * 1000).toInt(), false) else b.setProgress(0, 0, true)
        return b.build()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val ACTION_CANCEL = "io.github.berusella.wesearch.CANCEL"
        private const val EXTRA_KIND = "io.github.berusella.wesearch.KIND"
    }
}
