package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.DownloadJobs.Reasons
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobSnapshot
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.Outcome
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.logic.QueueFile
import io.github.berusella.wesearch.steam.NotSignedInException
import io.github.berusella.wesearch.steam.SteamConnection
import io.github.berusella.wesearch.steam.SteamOfflineException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job as CoJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import weworkshop.steam.WorkshopDownloader.Result as DownloadResult

/** What Steam says about an item before the download. */
data class ItemInfo(val status: Status, val title: String?, val appId: Int, val fileSize: Long?, val detail: String? = null) {
    enum class Status { OK, NOT_FOUND, NO_ACCESS, OTHER }
}

/** One logged-on, signed-in Steam session lent to a job. */
interface DlSession {
    /** The Steam login id this session logged on with (distinct per slot). */
    val loginId: Int

    /** False once Steam or the network dropped the connection. */
    val alive: Boolean

    /** Null when Steam returns no entry. Throws on a transport problem. */
    suspend fun itemInfo(id: Long): ItemInfo?

    /** Downloads into [dir]; never throws except for cancellation. Stops soon after [isCancelled] turns true. */
    suspend fun download(id: Long, dir: File, stallSec: Long, isCancelled: () -> Boolean, onProgress: (Float) -> Unit, log: (String) -> Unit): DownloadResult
}

/** Everything outside the queue's own logic: Steam, storage, the media scanner. Faked in JVM tests. */
interface DownloadEnv {
    /** A saved Steam login exists (else jobs go to needs_login without contacting Steam). */
    fun hasLogin(): Boolean

    /** What getting a session involves right now: nothing (a signed-in session is up), a sign-in, or a connect. */
    fun sessionPhase(): Phase = Phase.CONNECTING

    /** zstd and crypto self-checks; a problem in plain words, or null. */
    fun selfCheck(): String? = null

    /** Why [root] can't take a download now (no permission, can't create or write), or null. Creates its last component. */
    fun storageProblem(root: File): String?

    /** Free bytes where [root] lives, or null when unknown. */
    fun freeBytes(root: File): Long?

    /**
     * Runs [block] with the signed-in session for download slot [slot]. Throws
     * [NotSignedInException] (no or rejected login) or [SteamOfflineException].
     */
    suspend fun <T> withSession(slot: Int, block: suspend (DlSession) -> T): T

    /** Tells other apps about the new files (MediaScannerConnection). */
    fun mediaScan(files: List<File>) {}
}

/**
 * Queue numbers for the notification: "Downloading 2 of 5". [waiting]: jobs are queued but wait
 * for the network or for Steam to answer again.
 */
data class QueueSummary(val running: Job?, val position: Int, val total: Int, val working: Boolean, val paused: Boolean, val waiting: Boolean = false)

/**
 * The download dispatcher (plan section 1, "Download flow"; we-browser downloads.py `Manager`).
 *
 * - The job list lives in jobs.json ([store]), written on every transition and at most every
 *   [saveEveryMs] for progress alone. [state] is what the UI shows.
 * - Nothing starts until [setAppOpened] (the activity started): at process start, jobs found
 *   running go back to the front as queued and resume when the app is opened.
 * - Up to [concurrency] jobs run, each on its own slot (and Steam login id). The app ships with
 *   one: JavaSteam 1.8.0's DepotDownloader keeps its depot config in a process-wide singleton
 *   (`DepotConfigStore.instance`), so two downloads in one process would write each other's
 *   manifest ids, whatever session they use.
 * - Per job: preflight (signed in, self-checks, storage, free space), then the session, item
 *   details, the incomplete marker, the download with progress and cancel, verification, the
 *   complete marker, a media scan. A dropped connection is retried once on a new session.
 * - needs_login pauses the queue; [resume] (after a sign-in) queues those jobs again.
 * - Offline (stage 6): while the phone has no network ([setNetwork]) or Steam could not be
 *   reached ([onSteamReachable] clears that), nothing starts; queued jobs simply wait. A job
 *   that can't get a session for those reasons, or is running when the network goes away, is
 *   stopped and put back at the front of the queue with its attempt not counted, and resumes
 *   by itself when the connection returns (files kept; the downloader continues where it was).
 */
class DownloadQueue(
    private val scope: CoroutineScope,
    private val store: JsonStore<QueueFile>,
    private val env: DownloadEnv,
    private val root: () -> File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    private val concurrency: () -> Int = { 1 },
    private val saveEveryMs: Long = 5_000,
    private val stallSec: Long = 120,
    private val timeoutSec: (Long?) -> Long = DownloadJobs::autoTimeoutSec,
    /** A job ended (any state): the library rescans. */
    private val onFinished: (Job) -> Unit = {},
    /** True while at least one job runs (wake lock). */
    private val onRunningChanged: (Boolean) -> Unit = {},
) {
    private class Run(val slot: Int) {
        /** finish() ran (from the runner, or from the completion handler when it never started). */
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile var coroutine: CoJob? = null
        @Volatile var inDownloader = false
        @Volatile var stop: Stop? = null
    }

    private enum class Stop { USER, SIGNED_OUT, SUSPEND, OFFLINE }

    private class Dropped : Exception("connection lost")

    private val lock = Any()
    private val _state = MutableStateFlow(QueueFile())
    val state: StateFlow<QueueFile> = _state.asStateFlow()
    val jobs: StateFlow<List<Job>> = state.map { it.jobs }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val runs = HashMap<Long, Run>()
    private var runningNotified = false
    @Volatile private var opened = false
    @Volatile private var loaded = false
    private var lastSave = 0L
    private var finishedInBatch = 0
    private val saves = Channel<Unit>(Channel.CONFLATED)

    /** The phone has a network (set by the app's ConnectivityManager callback). */
    @Volatile private var network = true

    /** A job could not reach Steam although the phone had a network; set back when the link is up. */
    @Volatile private var steamUnreachable = false

    private val _summary = MutableStateFlow(QueueSummary(null, 0, 0, working = false, paused = false))
    val summary: StateFlow<QueueSummary> = _summary.asStateFlow()

    init {
        scope.launch {
            for (s in saves) {
                try {
                    store.write(_state.value)
                } catch (e: Exception) {
                    log("Could not save the download queue (${e.javaClass.simpleName})")
                }
            }
        }
    }

    /** True while a job runs (the Steam connection keeps reconnecting meanwhile). */
    val isRunning: Boolean get() = synchronized(lock) { runs.isNotEmpty() }

    /** A job runs, or jobs wait only for the connection: the Steam connection keeps trying meanwhile. */
    val hasPendingWork: Boolean
        get() = synchronized(lock) { runs.isNotEmpty() || (opened && !_state.value.paused && _state.value.jobs.any { it.state == JobState.QUEUED }) }

    /** Nothing new starts while this is false. */
    private val canStart: Boolean get() = network && !steamUnreachable

    /**
     * The phone's network came or went. Going away stops a running job and puts it back at the
     * front (it waits); coming back starts the queue again.
     */
    fun setNetwork(available: Boolean) {
        if (network == available) return
        network = available
        if (available) {
            // A new network: Steam gets another chance at once.
            steamUnreachable = false
            log("Download queue: network available")
            kick()
        } else {
            val stopping = synchronized(lock) {
                publishSummary()
                runs.toMap()
            }
            log("Download queue: no network" + if (stopping.isNotEmpty()) "; the running download waits for it" else "")
            stopping.forEach { (id, run) -> stopRun(id, run, Stop.OFFLINE) }
        }
    }

    /** The Steam connection is up again: jobs that waited for Steam may start. */
    fun onSteamReachable() {
        if (!steamUnreachable) return
        steamUnreachable = false
        log("Download queue: Steam is reachable again")
        kick()
    }

    /** Reads jobs.json; jobs left running by a killed process go back to the front. Call once, off the main thread. */
    fun load() {
        val saved = store.read() ?: QueueFile()
        val clean = saved.copy(jobs = saved.jobs.filter { it.id > 0 }.distinctBy { it.id })
        val recovered = DownloadJobs.recover(clean)
        val n = clean.jobs.count { it.state == JobState.RUNNING }
        synchronized(lock) {
            // Jobs added before the file was read (unlikely) stay.
            val extra = _state.value.jobs.filter { j -> recovered.jobs.none { it.id == j.id } }
            setState(recovered.copy(jobs = recovered.jobs + extra))
            loaded = true
        }
        if (n > 0) log("Download queue: $n interrupted download(s) queued again at the front")
        if (recovered.jobs.isNotEmpty()) log("Download queue: ${recovered.jobs.size} job(s), ${recovered.jobs.count { it.state.active }} to do")
        save()
        kick()
    }

    /** The activity started: from now on queued jobs run (also after it stops again). */
    fun setAppOpened() {
        opened = true
        kick()
    }

    // ---- actions -------------------------------------------------------------------------

    fun enqueue(snap: JobSnapshot, force: Boolean = false): DownloadJobs.EnqueueResult {
        val complete = !force && Library.entryFor(root(), snap.id, _state.value.job(snap.id))?.complete == true
        val r = synchronized(lock) {
            val r = DownloadJobs.enqueue(_state.value, snap, clock(), complete, force)
            setState(r.queue)
            r
        }
        if (r is DownloadJobs.EnqueueResult.Created) {
            log("Queued item ${snap.id}" + if (_state.value.paused) " (the queue is paused until you sign in)" else "")
            save()
            kick()
        }
        return r
    }

    fun cancel(id: Long) {
        val run = synchronized(lock) {
            val before = _state.value.job(id)?.state
            setState(DownloadJobs.cancel(_state.value, id, clock()))
            if (before == JobState.QUEUED) log("Cancelled queued item $id")
            runs[id]
        }
        save()
        if (run != null) stopRun(id, run, Stop.USER)
    }

    fun cancelAll() {
        val ids = _state.value.jobs.filter { it.state.active }.map { it.id }
        if (ids.isNotEmpty()) log("Cancel all: ${ids.size} download(s)")
        ids.forEach(::cancel)
    }

    fun retry(id: Long): DownloadJobs.RetryResult {
        val r = synchronized(lock) {
            val r = DownloadJobs.retry(_state.value, id, clock(), env.hasLogin())
            setState(r.queue)
            r
        }
        save()
        kick()
        return r
    }

    /** Removes a finished job from the list (files stay). False while it runs. */
    fun remove(id: Long): Boolean {
        val ok = synchronized(lock) {
            val q = DownloadJobs.remove(_state.value, id) ?: return@synchronized false
            setState(q)
            true
        }
        if (ok) {
            save()
            kick()
        }
        return ok
    }

    /** The job record goes with a deleted folder. */
    fun forget(id: Long) {
        synchronized(lock) {
            if (_state.value.job(id)?.state?.active == true) return
            setState(DownloadJobs.remove(_state.value, id) ?: return)
        }
        save()
    }

    fun clearFinished() {
        synchronized(lock) { setState(DownloadJobs.clearFinished(_state.value)) }
        save()
        kick()
    }

    /** After a successful sign-in: needs-login jobs are queued again and the queue runs. */
    fun resume() {
        val was = synchronized(lock) {
            val q = _state.value
            if (!q.paused && q.jobs.none { it.state == JobState.NEEDS_LOGIN }) return
            setState(DownloadJobs.resume(q, clock()))
            q.jobs.count { it.state == JobState.NEEDS_LOGIN }
        }
        log("Download queue resumed after sign-in ($was job(s) queued again)")
        save()
        kick()
    }

    /** Sign-out: running jobs stop as needs_login (files kept) and the queue pauses until the next sign-in. */
    fun onSignedOut() {
        val stopping = synchronized(lock) {
            if (_state.value.jobs.none { it.state.active }) return
            setState(DownloadJobs.pauseForLogin(_state.value, null))
            runs.toMap()
        }
        save()
        stopping.forEach { (id, run) -> stopRun(id, run, Stop.SIGNED_OUT) }
    }

    /** Android's time limit for the foreground service: running jobs go back to the front and nothing new starts until the app is opened again. */
    fun suspendAll() {
        val stopping = synchronized(lock) {
            opened = false
            // Queued jobs no longer count as work: the summary (and the service) must see that now,
            // also when nothing runs (B-L9).
            publishSummary()
            runs.toMap()
        }
        if (stopping.isNotEmpty()) log("Stopping ${stopping.size} download(s); they resume when the app is opened")
        stopping.forEach { (id, run) -> stopRun(id, run, Stop.SUSPEND) }
        save()
    }

    /** Writes jobs.json now (task removed, process may die). */
    fun saveNow() = save()

    private fun stopRun(id: Long, run: Run, why: Stop) {
        // The user's Cancel wins over a stop that would put the job back in the queue (B-L8).
        if (run.stop == null || (why == Stop.USER && (run.stop == Stop.OFFLINE || run.stop == Stop.SUSPEND))) run.stop = why
        log("Stopping download $id (${why.name.lowercase().replace('_', ' ')})")
        // The downloader polls its cancel check every second; before that, cancel the coroutine
        // (that also interrupts a blocking connect or logon).
        if (!run.inDownloader) run.coroutine?.cancel()
    }

    // ---- dispatcher ----------------------------------------------------------------------

    private fun kick() {
        synchronized(lock) {
            if (!opened || !loaded || !canStart) {
                syncRunning()
                publishSummary()
                return
            }
            val limit = concurrency().coerceIn(1, 2)
            var startedOne = false
            while (true) {
                val id = DownloadJobs.next(_state.value, limit, runs.keys) ?: break
                val slot = (0 until limit).first { s -> runs.values.none { it.slot == s } }
                setState(DownloadJobs.start(_state.value, id, slot, clock()))
                val run = Run(slot)
                runs[id] = run
                log("Starting download $id (attempt ${_state.value.job(id)?.attempts}, slot ${slot + 1})")
                val co = scope.launch { runJob(id, run) }
                run.coroutine = co
                // A run cancelled before its coroutine started never runs its body: finish it here.
                co.invokeOnCompletion { finish(id, run, stoppedOutcome(run) ?: Outcome(JobState.CANCELLED, "cancelled", Reasons.CANCELLED)) }
                startedOne = true
            }
            syncRunning(newJob = startedOne)
            publishSummary()
        }
        save()
    }

    /** Every change goes through here, so the summary (notification) follows progress too. Caller holds [lock]. */
    private fun setState(q: QueueFile) {
        _state.value = q
        publishSummary()
    }

    /**
     * Caller holds [lock]. [newJob]: a job just started, so `true` is reported again even when jobs
     * were running before: the wake lock is taken per job, with the job's own time limit, not once
     * for a whole batch that may run longer than the lock's expiry (review 1, B-L3).
     */
    private fun syncRunning(newJob: Boolean = false) {
        val now = runs.isNotEmpty()
        if (now != runningNotified || (now && newJob)) {
            runningNotified = now
            onRunningChanged(now)
        }
    }

    private fun publishSummary() {
        val q = _state.value
        val running = q.jobs.filter { it.state == JobState.RUNNING }.minByOrNull { it.startedAt ?: 0 }
        val active = q.jobs.count { it.state.active }
        if (active == 0) finishedInBatch = 0
        val queued = opened && !q.paused && q.jobs.any { it.state == JobState.QUEUED }
        val working = runs.isNotEmpty() || queued
        _summary.value = QueueSummary(running, finishedInBatch + 1, finishedInBatch + active, working, q.paused, waiting = queued && runs.isEmpty() && !canStart)
    }

    private suspend fun runJob(id: Long, run: Run) {
        val outcome = try {
            attempt(id, run)
        } catch (e: CancellationException) {
            stoppedOutcome(run) ?: Outcome(JobState.CANCELLED, "cancelled", Reasons.CANCELLED)
        } catch (e: Exception) {
            log("Download $id: internal error ${e.javaClass.simpleName}: ${e.message}")
            Outcome(JobState.FAILED, "internal", Reasons.failed("internal error (${e.javaClass.simpleName})"))
        }
        finish(id, run, outcome)
    }

    private fun stoppedOutcome(run: Run): Outcome? = when (run.stop) {
        Stop.USER -> Outcome(JobState.CANCELLED, "cancelled", Reasons.CANCELLED)
        Stop.SIGNED_OUT -> Outcome(JobState.NEEDS_LOGIN, "signed_out", Reasons.SIGNED_OUT)
        Stop.SUSPEND -> Outcome(JobState.QUEUED, "suspended", Reasons.SUSPENDED)
        Stop.OFFLINE -> waitOutcome()
        null -> null
    }

    private fun finish(id: Long, run: Run, o: Outcome) {
        if (!run.ended.compareAndSet(false, true)) return
        val job: Job?
        synchronized(lock) {
            runs.remove(id)
            setState(
                if (o.state == JobState.QUEUED) {
                    // Waiting for the connection is not an attempt: the count goes back.
                    DownloadJobs.requeueFront(_state.value, id, o.message ?: Reasons.SUSPENDED, refundAttempt = o.code == WAIT_CODE)
                } else {
                    DownloadJobs.finish(_state.value, id, o, clock())
                },
            )
            if (o.state != JobState.QUEUED) finishedInBatch++
            job = _state.value.job(id)
        }
        if (o.code == WAIT_CODE) {
            log("Download $id waits for the connection (queued again at the front)")
        } else {
            log("Download $id finished: ${o.state.name.lowercase()}" + (o.code?.let { " ($it)" } ?: "") + (o.message?.let { ": $it" } ?: ""))
        }
        if (o.state == JobState.NEEDS_LOGIN) log("Download queue paused until you sign in")
        save()
        job?.let(onFinished)
        kick()
    }

    // ---- one job -------------------------------------------------------------------------

    private fun update(f: (QueueFile) -> QueueFile) = synchronized(lock) { setState(f(_state.value)) }

    private fun setPhase(id: Long, p: Phase) {
        update { DownloadJobs.phase(it, id, p) }
        save()
    }

    private fun jobLog(id: Long, line: String) {
        update { DownloadJobs.log(it, id, line) }
        saveThrottled()
    }

    private fun cancelled(id: Long, run: Run) = run.stop != null || _state.value.job(id)?.cancelRequested == true

    private suspend fun attempt(id: Long, run: Run): Outcome {
        val job = _state.value.job(id) ?: return Outcome(JobState.CANCELLED, "cancelled", "Removed.")
        val base = root()

        // Preflight: nothing here talks to Steam.
        if (!env.hasLogin()) return Outcome(JobState.NEEDS_LOGIN, "no_login", Reasons.NO_LOGIN)
        env.selfCheck()?.let { return Outcome(JobState.FAILED, "self_check", it) }
        env.storageProblem(base)?.let { return Outcome(JobState.FAILED, "storage", it) }
        val dir = Library.resolveItemDir(base, id.toString())
            ?: return Outcome(JobState.FAILED, "unsafe_path", "The item folder is not a plain folder inside the download folder.")
        // Only the margin here: the size that counts is Steam's, known after the item details (B-L7).
        checkSpace(base, dir, null)?.let { return it }
        if (cancelled(id, run)) return stoppedOutcome(run) ?: Outcome(JobState.CANCELLED, "cancelled", Reasons.CANCELLED)

        var tries = 0
        while (true) {
            tries++
            // No network: don't spend the attempt on connects that can't work.
            if (!network) return waitOutcome()
            try {
                return onSession(id, run, dir, job)
            } catch (e: Dropped) {
                if (!network) return waitOutcome()
                if (tries >= 2) return Outcome(JobState.FAILED, "dropped", Reasons.DROPPED)
                jobLog(id, "The connection to Steam was lost; trying once more on a new connection")
                log("Download $id: connection lost; retrying once on a new connection")
            } catch (e: NotSignedInException) {
                val rejected = e.message?.contains("rejected", ignoreCase = true) == true
                return Outcome(JobState.NEEDS_LOGIN, if (rejected) "token_rejected" else "no_login", e.message?.takeIf { rejected } ?: Reasons.NO_LOGIN)
            } catch (e: SteamOfflineException) {
                // Steam can't be reached: wait for the link (or a network change) instead of failing.
                if (network) steamUnreachable = true
                log("Download $id: ${Reasons.offline(SteamConnection.describe(e.cause ?: e))}")
                return waitOutcome()
            }
        }
    }

    private fun waitOutcome() = Outcome(JobState.QUEUED, WAIT_CODE, Reasons.WAITING)

    private fun checkSpace(base: File, dir: File, fileSize: Long?): Outcome? {
        val existing = if (dir.isDirectory) Library.inspect(dir).size else 0L
        val need = DownloadJobs.spaceNeeded(fileSize, existing)
        val free = env.freeBytes(base) ?: return null
        return if (free < need) Outcome(JobState.FAILED, "no_space", Reasons.noSpace(need / 1_000_000, free / 1_000_000)) else null
    }

    private suspend fun onSession(id: Long, run: Run, dir: File, job: Job): Outcome {
        setPhase(id, env.sessionPhase())
        return env.withSession(run.slot) { s ->
            setPhase(id, Phase.READING_ITEM)
            jobLog(id, "Signed in (login id ${s.loginId}); reading the item")
            val info = try {
                s.itemInfo(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!s.alive) throw Dropped()
                // Only diagnostics; DepotDownloader looks the item up itself.
                jobLog(id, "Item details failed (${e.javaClass.simpleName}); trying the download anyway")
                null
            }
            when (info?.status) {
                ItemInfo.Status.NOT_FOUND -> return@withSession Outcome(JobState.NOT_FOUND, "not_found", Reasons.NOT_FOUND)
                ItemInfo.Status.NO_ACCESS -> return@withSession Outcome(JobState.NO_ACCESS, "no_access", Reasons.NO_ACCESS)
                ItemInfo.Status.OTHER -> jobLog(id, "Steam reports the item as ${info?.detail}; trying the download anyway")
                else -> Unit
            }
            if (info != null && info.appId != 0 && info.appId != WorkshopPaths.WALLPAPER_ENGINE_APP_ID) {
                return@withSession Outcome(JobState.FAILED, "wrong_app", Reasons.WRONG_APP)
            }
            if (info != null) update { DownloadJobs.details(it, id, info.title, info.fileSize) }
            val size = _state.value.job(id)?.fileSize
            if (cancelled(id, run)) return@withSession stoppedOutcome(run) ?: Outcome(JobState.CANCELLED, "cancelled", Reasons.CANCELLED)
            // Steam's size (or the snapshot's when Steam gave none) against the free space (B-L7).
            checkSpace(dir.parentFile ?: dir, dir, size)?.let { return@withSession it }

            // "incomplete" until a verified success replaces it.
            try {
                dir.mkdirs()
                Markers.writeIncomplete(dir, id, clock())
            } catch (e: Exception) {
                return@withSession Outcome(JobState.FAILED, "storage", "Can't write to ${dir.path}. Allow All files access, then retry.")
            }

            setPhase(id, Phase.DOWNLOADING)
            val limitSec = timeoutSec(size)
            val deadline = clock() + limitSec * 1000
            var timedOut = false
            run.inDownloader = true
            val res = try {
                s.download(
                    id, dir, stallSec,
                    isCancelled = {
                        if (clock() > deadline) timedOut = true
                        timedOut || cancelled(id, run) || !s.alive
                    },
                    onProgress = { f ->
                        update { DownloadJobs.progress(it, id, f * 100f) }
                        saveThrottled()
                    },
                    log = { line -> jobLog(id, line) },
                )
            } finally {
                run.inDownloader = false
            }
            when {
                run.stop != null || _state.value.job(id)?.cancelRequested == true ->
                    stoppedOutcome(run) ?: Outcome(JobState.CANCELLED, "cancelled", Reasons.CANCELLED)
                timedOut -> Outcome(JobState.FAILED, "timeout", Reasons.timeout(limitSec))
                !s.alive -> throw Dropped()
                else -> when (res) {
                    is DownloadResult.Done -> verify(id, dir, res)
                    is DownloadResult.Failure -> classify(res)
                }
            }
        }.also { o ->
            if (o.state == JobState.NOT_FOUND || o.state == JobState.NO_ACCESS || o.state == JobState.NEEDS_LOGIN) Library.removeIfOnlyMarker(dir)
        }
    }

    /** The job state for a failure kind; what the kind is, steam-core decided. */
    private fun classify(f: DownloadResult.Failure): Outcome = when (f) {
        is DownloadResult.Stalled -> Outcome(JobState.FAILED, "stall", Reasons.stall(f.lastError?.let { "last error: $it" } ?: "Steam stopped sending"))
        is DownloadResult.NoAccess -> Outcome(JobState.NO_ACCESS, "no_access", Reasons.NO_ACCESS)
        is DownloadResult.NotFound -> Outcome(JobState.NOT_FOUND, "not_found", Reasons.NOT_FOUND)
        // Cancelled only when the queue's own cancel check said so, which is handled before this.
        DownloadResult.Cancelled, is DownloadResult.Failed -> Outcome(JobState.FAILED, "download", Reasons.failed(f.detail))
    }

    /** After a successful run: the main file must be there; then the complete marker and a media scan (`_complete`). */
    private fun verify(id: Long, dir: File, res: DownloadResult.Done): Outcome {
        setPhase(id, Phase.VERIFYING)
        val info = Library.inspect(dir)
        val main = info.main ?: info.mainGuess
        if (main == null || info.files == 0) return Outcome(JobState.FAILED, "verify", Reasons.NO_MAIN_FILE)
        setPhase(id, Phase.FINISHING)
        val job = _state.value.job(id)
        try {
            Markers.writeComplete(
                dir, id,
                title = job?.title?.ifBlank { null } ?: info.projectTitle.orEmpty(),
                nowMs = clock(),
                video = main,
                preview = info.preview,
                size = info.size,
                type = Library.prettyType(info.type),
                alreadyPresent = false,
            )
        } catch (e: Exception) {
            return Outcome(JobState.FAILED, "verify", "Could not write ${Markers.NAME} in ${dir.path}.")
        }
        try {
            env.mediaScan(WorkshopFiles.visible(dir))
        } catch (e: Exception) {
            log("Media scan failed (${e.javaClass.simpleName}); other apps see the files a little later")
        }
        val note = Library.phoneStatus(info.type, info.main != null).second
        return Outcome(JobState.DONE, null, note, dir = dir.path, files = res.files, bytes = info.size)
    }

    // ---- persistence ---------------------------------------------------------------------

    companion object {
        /** Outcome code of a run put back to wait for the connection. */
        const val WAIT_CODE = "waiting"
    }

    private fun save() {
        // Before load() the state is not the file's: writing it would replace jobs.json (B-L10).
        if (!loaded) return
        lastSave = clock()
        saves.trySend(Unit)
    }

    private fun saveThrottled() {
        if (clock() - lastSave >= saveEveryMs) save()
    }
}

/** Files other apps should see after a download (no hidden bookkeeping). */
object WorkshopFiles {
    fun visible(dir: File): List<File> = dir.walkTopDown()
        .onEnter { it == dir || !it.name.startsWith(".") }
        .filter { it.isFile && !it.name.startsWith(".") }
        .toList()
}
