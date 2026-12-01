package io.github.berusella.wesearch.work

import io.github.berusella.wesearch.convert.ConversionsState
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.download.ItemFolder
import io.github.berusella.wesearch.download.QueueSummary
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.steam.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The port through which [BackgroundWork] keeps the process alive. Two adapters: the Android one
 * (`service.AndroidKeepAlive`: the foreground service, its notification, PowerManager) and a
 * JVM fake in the tests.
 */
interface KeepAlive {
    /**
     * Asks for the foreground service. Its first act is `startForeground` with
     * [BackgroundWork.serviceStarted]. A refusal (Android 12+ from the background) is logged, not thrown.
     */
    fun start()

    /** The notification shows [status] now (ignored while there is no service). */
    fun show(status: ForegroundStatus)

    /** Nothing needs to stay alive: leave the foreground and stop the service, unless a newer start is on its way. */
    fun stop()

    /** Holds a partial wake lock named [tag] for at most [timeoutMs]; the returned function releases it. */
    fun wakeLock(tag: String, timeoutMs: Long): () -> Unit
}

/** The three kinds of work as background work sees them; AppGraph adapts the queue, the connection and the conversions. */
interface Workers {
    val signIn: Flow<SessionState>
    val downloads: Flow<QueueSummary>
    val conversions: Flow<ConversionsState>
    fun cancelSignIn()
    fun cancelDownloads()

    /** Running downloads go back to the front of the queue; nothing new starts until the app is opened. */
    fun suspendDownloads()
    fun cancelConversions()
    fun convert(req: ConvertRequest)
}

/**
 * Background work: the three kinds of work that must survive the screen going off or the app
 * going to the background (an interactive sign-in, downloads, Scene conversions) and every rule
 * that keeps the process alive for them:
 * - [status], what the notification shows: downloads first, then a sign-in that waits for the
 *   user, then conversions; null when nothing needs to stay alive. A null shorter than the gap is
 *   bridged: between the last download and its automatic conversion, or a sign-in and the queue
 *   resuming, the service must not stop, because Android 12+ refuses to start it again from the
 *   background (review 1, B-M2 / A-5).
 * - The service starts when [status] becomes non-null (and when a password sign-in begins, while
 *   the user is still on the screen), and stops when it becomes null again.
 * - Wake locks: one per running download job (taken again for each job, B-L3), one while a
 *   conversion runs, one for each sign-in. Each is released exactly once.
 * - The notification's Cancel stops only what the notification is about (A-1).
 * - Android's time limit for the service stops all of it (downloads resume when the app is opened).
 * - A finished Scene download is handed to the converter when Settings says so.
 *
 * The calls from the work ([downloadsRunning], [conversionRunning], [signInBegun]) may come
 * while the caller holds its own lock: they take only this module's wake-lock guard, and call
 * nothing but [KeepAlive.wakeLock] or a release under it (review 1, B-L1).
 */
class BackgroundWork(
    scope: CoroutineScope,
    private val keepAlive: KeepAlive,
    private val workers: Workers,
    private val settings: () -> AppSettings,
    private val downloadRoot: () -> File,
    private val log: (String) -> Unit = {},
    private val logError: (String, Throwable?) -> Unit = { m, _ -> log("ERROR $m") },
    gapMs: Long = GAP_MS,
) {
    /** What the notification shows; null while nothing needs to stay alive (short gaps bridged). */
    val status: StateFlow<ForegroundStatus?> =
        combine(workers.signIn, workers.downloads, workers.conversions) { s, q, c -> ForegroundStatus.from(s, q) ?: ForegroundStatus.converting(c) }
            .bridgeNullGaps(gapMs)
            .stateIn(scope, SharingStarted.Eagerly, null)

    private val guard = Any()
    private val downloadWake = Hold(DOWNLOAD_TAG, DOWNLOAD_WAKE_MS)
    private val convertWake = Hold(CONVERT_TAG, CONVERT_WAKE_MS)

    init {
        // Started from the app only (never on boot); the service mirrors the status until it is null.
        scope.launch {
            var on = false
            status.collect { st ->
                when {
                    st == null -> if (on) {
                        on = false
                        keepAlive.stop()
                    }
                    !on -> {
                        on = true
                        keepAlive.start()
                    }
                    else -> keepAlive.show(st)
                }
            }
        }
    }

    // ---- reports from the work ------------------------------------------------------------

    /**
     * A password sign-in begins (called on the user's tap, so the service may still start):
     * the service starts and a wake lock keeps Steam polled while the screen is off (the sign-in
     * gives up after 15 minutes). Call the returned function when the sign-in ends; more calls do nothing.
     */
    fun signInBegun(): () -> Unit {
        keepAlive.start()
        val release = synchronized(guard) { keepAlive.wakeLock(SIGN_IN_TAG, SIGN_IN_WAKE_MS) }
        val ended = AtomicBoolean(false)
        return { if (ended.compareAndSet(false, true)) synchronized(guard) { release() } }
    }

    /**
     * True when a download job starts (also when one starts while another ran), false when none
     * runs: the wake lock is taken per job with the longest job's time limit (4 h; a little more).
     */
    fun downloadsRunning(running: Boolean) = downloadWake.set(running)

    /** True while a conversion runs (one at a time). */
    fun conversionRunning(running: Boolean) = convertWake.set(running)

    /**
     * A download ended (any state): a Scene that finished is converted for the phone when
     * Settings has "Convert scenes after download" on (the default). Scene means project.json
     * says so; the job's own type is not consulted.
     */
    fun downloadFinished(job: Job) {
        val s = settings()
        if (job.state != JobState.DONE || !s.convertAfterDownload) return
        try {
            val item = ItemFolder.open(downloadRoot(), job.id)?.read(job) ?: return
            if (!item.sceneProject) return
            workers.convert(ConvertRequest(job.id, job.title.ifBlank { item.title }, s.quality, auto = true))
        } catch (e: Exception) {
            logError("Could not start the conversion after download", e)
        }
    }

    // ---- the service and the app ----------------------------------------------------------

    /** What a start of the service shows at once ([ServiceStart.show]) and whether it should stop again right away. */
    data class ServiceStart(val show: ForegroundStatus, val stopNow: Boolean)

    /**
     * The service was started: `startForeground` must be called for every start, even when the
     * work already ended; then the service stops at once, because nothing else would stop the
     * "Finishing" notification (review 1, A-6).
     */
    fun serviceStarted(): ServiceStart {
        val st = status.value
        return ServiceStart(st ?: FINISHING, stopNow = st == null)
    }

    /**
     * The notification's Cancel: stops only what the notification showed when it was built
     * ([kind]; the current status when unknown). Cancel on "Signing in" must not also cancel
     * queued downloads or a conversion (review 1, A-1).
     */
    fun cancel(kind: ForegroundStatus.Kind?) {
        val k = kind ?: status.value?.kind
        log("Cancel tapped in the notification (${k?.name?.lowercase() ?: "nothing to cancel"})")
        when (k) {
            ForegroundStatus.Kind.DOWNLOADS -> workers.cancelDownloads()
            ForegroundStatus.Kind.SIGN_IN -> workers.cancelSignIn()
            ForegroundStatus.Kind.CONVERSION -> workers.cancelConversions()
            null -> {}
        }
    }

    /**
     * Android 15+ limits dataSync services to 6 hours a day and the service must stop within
     * seconds. Everything it kept alive stops: running downloads go back to the front of the
     * queue (saved in jobs.json) and resume when the app is opened again; a sign-in and
     * conversions are cancelled (a conversion would otherwise go on without the service).
     */
    fun timeLimitReached() {
        log("Foreground service time limit reached; stopping downloads until the app is opened again, and any sign-in or conversion")
        workers.suspendDownloads()
        workers.cancelSignIn()
        workers.cancelConversions()
    }

    /** The activity started: (re)starts the service while work exists, e.g. after Android refused a start from the background (A-5). */
    fun appStarted() {
        if (status.value != null) keepAlive.start()
    }

    /** A wake lock that is held or not; setting it again replaces it (a new time limit). */
    private inner class Hold(private val tag: String, private val timeoutMs: Long) {
        private var release: (() -> Unit)? = null

        fun set(on: Boolean) = synchronized(guard) {
            release?.invoke()
            release = if (on) keepAlive.wakeLock(tag, timeoutMs) else null
        }
    }

    companion object {
        const val GAP_MS = 3_000L
        const val DOWNLOAD_TAG = "WeSearch:download"
        const val CONVERT_TAG = "WeSearch:convert"
        const val SIGN_IN_TAG = "WeSearch:signin"
        const val DOWNLOAD_WAKE_MS = 5 * 60 * 60 * 1000L
        const val CONVERT_WAKE_MS = 60 * 60 * 1000L
        const val SIGN_IN_WAKE_MS = 20 * 60 * 1000L

        /** Shown by a start that came after the work ended, for the moment before the service stops. */
        val FINISHING = ForegroundStatus("WE Search", "Finishing", null)
    }
}
