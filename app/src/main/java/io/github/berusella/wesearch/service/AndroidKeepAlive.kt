package io.github.berusella.wesearch.service

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.work.ForegroundStatus
import io.github.berusella.wesearch.work.KeepAlive
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The Android adapter of [KeepAlive]: [SteamService] for the foreground and the notification,
 * PowerManager for wake locks. Notification changes and stops run on the main thread, in order,
 * like the service's own calls; a burst of status changes is shown as its newest one.
 */
class AndroidKeepAlive(private val context: Context) : KeepAlive {
    private val main = Handler(Looper.getMainLooper())

    /** The running service, between its onCreate and onDestroy (main thread only). */
    private var service: SteamService? = null

    private val latest = AtomicReference<ForegroundStatus?>(null)
    private val showPosted = AtomicBoolean(false)

    internal fun attach(s: SteamService) {
        service = s
    }

    internal fun detach(s: SteamService) {
        if (service === s) service = null
    }

    override fun start() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, SteamService::class.java))
        } catch (e: Exception) {
            // The work still runs; it is just less protected from being killed in the background.
            AppLog.e("Could not start the foreground service", e)
        }
    }

    override fun show(status: ForegroundStatus) {
        latest.set(status)
        if (showPosted.getAndSet(true)) return
        main.post {
            showPosted.set(false)
            latest.getAndSet(null)?.let { service?.show(it) }
        }
    }

    override fun stop() {
        main.post {
            latest.set(null)
            service?.leaveForeground()
        }
    }

    override fun wakeLock(tag: String, timeoutMs: Long): () -> Unit {
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        wake.acquire(timeoutMs)
        return { if (wake.isHeld) wake.release() }
    }
}
