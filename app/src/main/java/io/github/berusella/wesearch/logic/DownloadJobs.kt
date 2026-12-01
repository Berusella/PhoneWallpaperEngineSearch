package io.github.berusella.wesearch.logic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Job states, named as in we-browser's downloads.py (`STATES`). */
@Serializable
enum class JobState {
    @SerialName("queued") QUEUED,
    @SerialName("running") RUNNING,
    @SerialName("done") DONE,
    @SerialName("failed") FAILED,
    @SerialName("cancelled") CANCELLED,
    @SerialName("needs_login") NEEDS_LOGIN,
    @SerialName("not_found") NOT_FOUND,
    @SerialName("no_access") NO_ACCESS,
    ;

    val active: Boolean get() = this == QUEUED || this == RUNNING
    val retryable: Boolean get() = this in DownloadJobs.RETRYABLE
    val finished: Boolean get() = this in DownloadJobs.FINISHED
}

/** What a running job is doing; the queue row and the detail box show it (core.js `DL_PHASES`). */
@Serializable
enum class Phase(val text: String) {
    @SerialName("waiting") WAITING("Waiting…"),
    @SerialName("connecting") CONNECTING("Connecting to Steam…"),
    @SerialName("signing_in") SIGNING_IN("Signing in…"),
    @SerialName("reading_item") READING_ITEM("Reading item…"),
    @SerialName("downloading") DOWNLOADING("Downloading"),
    @SerialName("verifying") VERIFYING("Verifying…"),
    @SerialName("finishing") FINISHING("Finishing…"),
}

/**
 * One download job as saved in jobs.json. Times are epoch milliseconds. [progress] is a
 * percentage (0..100) once the downloader reports one. [slot] is the download slot (and with
 * it the Steam login id) while the job runs.
 */
@Serializable
data class Job(
    val id: Long,
    val title: String = "",
    val previewUrl: String? = null,
    val fileSize: Long? = null,
    val type: String? = null,
    // Unknown values from a newer version read as failed (JsonStore coerces them to the default).
    val state: JobState = JobState.FAILED,
    val phase: Phase? = null,
    val progress: Float? = null,
    val error: String? = null,
    val errorCode: String? = null,
    val note: String? = null,
    val attempts: Int = 0,
    val createdAt: Long = 0,
    val queuedAt: Long = 0,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val cancelRequested: Boolean = false,
    val slot: Int? = null,
    val log: List<String> = emptyList(),
    /** After a successful run: where it went and what is there. */
    val dir: String? = null,
    val files: Int? = null,
    val bytes: Long? = null,
)

/** jobs.json: the job list plus the needs-login pause (downloads.py `Manager._save_locked`). */
@Serializable
data class QueueFile(
    val version: Int = 1,
    val paused: Boolean = false,
    val pauseReason: String? = null,
    val loginItem: Long? = null,
    val jobs: List<Job> = emptyList(),
) {
    fun job(id: Long): Job? = jobs.firstOrNull { it.id == id }
}

/** What a tap on Download carries over from the item (core.js `dlSnapshot`). */
data class JobSnapshot(val id: Long, val title: String = "", val previewUrl: String? = null, val fileSize: Long? = null, val type: String? = null)

/** How a run ended: the state, a short machine code and the plain-language reason. */
data class Outcome(
    val state: JobState,
    val code: String? = null,
    val message: String? = null,
    val dir: String? = null,
    val files: Int? = null,
    val bytes: Long? = null,
)

/**
 * The download queue's state machine, ported from we-browser's downloads.py (`Manager`) and the
 * pure download helpers of core.js. Every function takes the queue and returns a new one; the
 * dispatcher ([io.github.berusella.wesearch.download.DownloadQueue]) does the I/O around them.
 */
object DownloadJobs {
    val RETRYABLE = setOf(JobState.FAILED, JobState.CANCELLED, JobState.NOT_FOUND, JobState.NO_ACCESS, JobState.NEEDS_LOGIN)
    /** Removed by "Clear finished". needs_login stays: it waits for the sign-in. */
    val FINISHED = setOf(JobState.DONE, JobState.FAILED, JobState.CANCELLED, JobState.NOT_FOUND, JobState.NO_ACCESS)
    const val PAUSE_NEEDS_LOGIN = "needs_login"
    const val LOG_LINES = 30

    // Timeout rule (auto_timeout): at least 10 min, the size at 100 KB/s, at most 4 h.
    const val MIN_TIMEOUT_SEC = 10 * 60L
    const val SLOW_RATE = 100_000L
    const val TIMEOUT_CAP_SEC = 4 * 3600L
    // Free space before a download (SPACE_FACTOR, SPACE_MARGIN).
    const val SPACE_FACTOR = 1.2
    const val SPACE_MARGIN = 50_000_000L

    val LABELS = mapOf(
        JobState.QUEUED to "Queued",
        JobState.RUNNING to "Downloading",
        JobState.DONE to "Downloaded",
        JobState.FAILED to "Failed",
        JobState.CANCELLED to "Cancelled",
        JobState.NEEDS_LOGIN to "Needs sign-in",
        JobState.NOT_FOUND to "Not found",
        JobState.NO_ACCESS to "No access",
    )

    // Plain-language reasons, one place.
    object Reasons {
        const val CANCELLED = "Cancelled. Files were kept, so Retry resumes."
        const val CANCELLED_QUEUED = "Cancelled before it started."
        const val NO_LOGIN = "Not signed in to Steam. Sign in (Settings, Account); the queue then resumes by itself."
        const val SIGNED_OUT = "Signed out of Steam while downloading. Sign in again; the queue then resumes by itself."
        const val NOT_FOUND = "Steam has no downloadable content for this item (removed, private or not a wallpaper)."
        const val NO_ACCESS = "This item is not available from this Steam account."
        const val WRONG_APP = "This item belongs to another game, not Wallpaper Engine."
        const val NO_MAIN_FILE = "The download finished but no wallpaper file was found in the folder."
        const val DROPPED = "The connection to Steam was lost twice in a row. Retry resumes where it left off."
        const val INTERRUPTED = "Interrupted when the app was closed; queued again."
        const val SUSPENDED = "Stopped by Android's time limit for background work; resumes when you open the app."
        const val AFTER_SIGN_IN = "Queued again after sign-in."
        const val WAITING = "Waiting for a connection; starts again by itself."
        fun timeout(sec: Long) = "Timed out after ${sec / 60} min. Retry resumes where it left off."
        fun stall(detail: String) = "No progress for 2 minutes ($detail). Retry resumes where it left off."
        fun offline(detail: String) = "Steam can't be reached ($detail). Retry when the phone is online."
        fun noSpace(needMb: Long, freeMb: Long) = "Not enough free space: about $needMb MB needed, $freeMb MB free."
        fun failed(detail: String) = "The download failed: ${detail.trimEnd('.')}. Retry resumes where it left off."
    }

    /** Job timeout in seconds for [fileSize] bytes (downloads.py `auto_timeout`). */
    fun autoTimeoutSec(fileSize: Long?): Long {
        val size = if (fileSize != null && fileSize > 0) fileSize else 0L
        return minOf(TIMEOUT_CAP_SEC, maxOf(MIN_TIMEOUT_SEC, size / SLOW_RATE))
    }

    /** Bytes that must be free before downloading [fileSize] into a folder that already holds [existing]. */
    fun spaceNeeded(fileSize: Long?, existing: Long): Long {
        // In Double, clamped: a size near Long.MAX_VALUE (an edited favorite) must not wrap to 0 (B-L7).
        val size = (fileSize ?: 0L).coerceAtLeast(0L).toDouble()
        val need = size * SPACE_FACTOR + SPACE_MARGIN - existing.coerceAtLeast(0L).toDouble()
        return if (need >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else maxOf(0L, need.toLong())
    }

    // ---- transitions ---------------------------------------------------------------------

    /** Process start (`Manager._load`): jobs found running go back to the front as queued. */
    fun recover(q: QueueFile): QueueFile {
        val stuck = q.jobs.filter { it.state == JobState.RUNNING }.sortedBy { it.startedAt ?: 0 }
        if (stuck.isEmpty()) return q.copy(jobs = q.jobs.map { it.copy(cancelRequested = false) })
        val front = (q.jobs.filter { it.state == JobState.QUEUED }.minOfOrNull { it.queuedAt } ?: 0L) - stuck.size
        val ids = stuck.mapIndexed { i, j -> j.id to front + i }.toMap()
        return q.copy(
            jobs = q.jobs.map { j ->
                val at = ids[j.id]
                if (at == null) j.copy(cancelRequested = false)
                else j.copy(state = JobState.QUEUED, phase = null, slot = null, queuedAt = at, cancelRequested = false, note = Reasons.INTERRUPTED)
            },
        )
    }

    sealed interface EnqueueResult {
        val queue: QueueFile
        data class Created(override val queue: QueueFile, val job: Job) : EnqueueResult
        data class AlreadyActive(override val queue: QueueFile, val job: Job) : EnqueueResult
        data class AlreadyDownloaded(override val queue: QueueFile) : EnqueueResult
    }

    /**
     * Adds [snap] (downloads.py `enqueue`): an item already queued or running keeps its job; an
     * item complete on disk is not downloaded again unless [force]; otherwise a new or finished
     * job (re)enters the queue at the end. [now] must grow between calls (it orders the queue).
     */
    fun enqueue(q: QueueFile, snap: JobSnapshot, now: Long, completeOnDisk: Boolean, force: Boolean = false): EnqueueResult {
        val old = q.job(snap.id)
        if (old != null && old.state.active) return EnqueueResult.AlreadyActive(q, old)
        if (completeOnDisk && !force) return EnqueueResult.AlreadyDownloaded(q)
        val base = old ?: Job(id = snap.id, createdAt = now)
        val job = base.copy(
            title = snap.title.ifBlank { base.title },
            previewUrl = snap.previewUrl ?: base.previewUrl,
            fileSize = snap.fileSize?.takeIf { it > 0 } ?: base.fileSize,
            type = snap.type ?: base.type,
            state = JobState.QUEUED,
            phase = null, progress = null, error = null, errorCode = null, note = null,
            queuedAt = nextQueuedAt(q, now), finishedAt = null, cancelRequested = false, slot = null,
            dir = null, files = null, bytes = null,
        )
        return EnqueueResult.Created(put(q, job), job)
    }

    /** Queued: cancelled at once. Running: marked; the runner stops and keeps the files. */
    fun cancel(q: QueueFile, id: Long, now: Long): QueueFile {
        val j = q.job(id) ?: return q
        return when (j.state) {
            JobState.QUEUED -> put(
                q,
                j.copy(state = JobState.CANCELLED, errorCode = "cancelled", error = Reasons.CANCELLED_QUEUED, finishedAt = now, phase = null),
            )
            JobState.RUNNING -> put(q, j.copy(cancelRequested = true))
            else -> q
        }
    }

    sealed interface RetryResult {
        val queue: QueueFile
        data class Queued(override val queue: QueueFile) : RetryResult
        /** A needs-login job while still not signed in: nothing changes. */
        data class NeedsSignIn(override val queue: QueueFile) : RetryResult
        data class NotRetryable(override val queue: QueueFile) : RetryResult
    }

    /**
     * Retry (downloads.py `retry`): failed, cancelled, not found, no access go back to the end
     * of the queue. A needs-login job resumes the whole queue, but only when [hasLogin].
     */
    fun retry(q: QueueFile, id: Long, now: Long, hasLogin: Boolean): RetryResult {
        val j = q.job(id) ?: return RetryResult.NotRetryable(q)
        if (j.state.active) return RetryResult.Queued(q)
        if (!j.state.retryable) return RetryResult.NotRetryable(q)
        if (j.state == JobState.NEEDS_LOGIN) {
            return if (hasLogin) RetryResult.Queued(resume(q, now)) else RetryResult.NeedsSignIn(q)
        }
        return RetryResult.Queued(
            put(q, j.copy(state = JobState.QUEUED, phase = null, progress = null, error = null, errorCode = null, note = null, queuedAt = nextQueuedAt(q, now), finishedAt = null)),
        )
    }

    /** Drops a job from the list; files stay. A running job must be cancelled first (null). */
    fun remove(q: QueueFile, id: Long): QueueFile? {
        val j = q.job(id) ?: return q
        if (j.state == JobState.RUNNING) return null
        return settlePause(q.copy(jobs = q.jobs.filter { it.id != id }))
    }

    fun clearFinished(q: QueueFile): QueueFile = settlePause(q.copy(jobs = q.jobs.filter { !it.state.finished }))

    /** After a sign-in: needs-login jobs are queued again and the queue runs (downloads.py `resume`). */
    fun resume(q: QueueFile, now: Long): QueueFile {
        var t = nextQueuedAt(q, now)
        val jobs = q.jobs.sortedBy { it.queuedAt }.map { j ->
            if (j.state != JobState.NEEDS_LOGIN) j
            else j.copy(state = JobState.QUEUED, phase = null, error = null, errorCode = null, note = Reasons.AFTER_SIGN_IN, queuedAt = t++, finishedAt = null)
        }
        return q.copy(paused = false, pauseReason = null, loginItem = null, jobs = order(q, jobs))
    }

    /** Pauses the queue because Steam needs a sign-in (nothing new starts; running jobs are stopped by the caller). */
    fun pauseForLogin(q: QueueFile, item: Long?): QueueFile =
        q.copy(paused = true, pauseReason = PAUSE_NEEDS_LOGIN, loginItem = item ?: q.loginItem)

    /** The next job to start, or null (paused, or nothing queued). [running] = ids the dispatcher runs now. */
    fun next(q: QueueFile, limit: Int, running: Set<Long>): Long? {
        if (q.paused || running.size >= limit) return null
        return q.jobs.filter { it.state == JobState.QUEUED && it.id !in running }.minByOrNull { it.queuedAt }?.id
    }

    fun start(q: QueueFile, id: Long, slot: Int, now: Long): QueueFile {
        val j = q.job(id) ?: return q
        return put(
            q,
            j.copy(
                state = JobState.RUNNING, phase = Phase.WAITING, progress = null, error = null, errorCode = null,
                startedAt = now, finishedAt = null, attempts = j.attempts + 1, log = emptyList(), slot = slot, cancelRequested = false,
            ),
        )
    }

    fun phase(q: QueueFile, id: Long, phase: Phase): QueueFile {
        val j = q.job(id)?.takeIf { it.state == JobState.RUNNING } ?: return q
        return if (j.phase == phase) q else put(q, j.copy(phase = phase))
    }

    /** Progress only moves forward: DepotDownloader reports from several threads. */
    fun progress(q: QueueFile, id: Long, percent: Float): QueueFile {
        val j = q.job(id)?.takeIf { it.state == JobState.RUNNING } ?: return q
        val p = percent.coerceIn(0f, 100f)
        if (j.progress != null && p <= j.progress) return q
        return put(q, j.copy(progress = p, phase = Phase.DOWNLOADING))
    }

    fun log(q: QueueFile, id: Long, line: String): QueueFile {
        val j = q.job(id) ?: return q
        return put(q, j.copy(log = (j.log + line.take(400)).takeLast(LOG_LINES)))
    }

    /** Learned from Steam during the run: the title and size, when the snapshot had none. */
    fun details(q: QueueFile, id: Long, title: String?, fileSize: Long?): QueueFile {
        val j = q.job(id) ?: return q
        return put(
            q,
            j.copy(
                title = j.title.ifBlank { title.orEmpty() },
                // Steam's size wins over the snapshot's, which may be stale or edited (B-L7).
                fileSize = fileSize?.takeIf { it > 0 } ?: j.fileSize?.takeIf { it > 0 },
            ),
        )
    }

    /** A run ended. needs_login pauses the queue (`_finish`). */
    fun finish(q: QueueFile, id: Long, o: Outcome, now: Long): QueueFile {
        val j = q.job(id) ?: return q
        val done = j.copy(
            state = o.state, errorCode = o.code, error = o.message, finishedAt = now, phase = null, slot = null, cancelRequested = false,
            progress = if (o.state == JobState.DONE) 100f else j.progress,
            dir = o.dir ?: j.dir, files = o.files ?: j.files, bytes = o.bytes ?: j.bytes,
        )
        val q2 = put(q, done)
        return if (o.state == JobState.NEEDS_LOGIN) pauseForLogin(q2, id) else q2
    }

    /** A running job goes back to the front of the queue (Android stopped the work; it resumes later). */
    fun requeueFront(q: QueueFile, id: Long, note: String, refundAttempt: Boolean = false): QueueFile {
        val j = q.job(id) ?: return q
        val front = (q.jobs.filter { it.state == JobState.QUEUED }.minOfOrNull { it.queuedAt } ?: 0L) - 1
        val attempts = if (refundAttempt) maxOf(0, j.attempts - 1) else j.attempts
        return put(q, j.copy(state = JobState.QUEUED, phase = null, slot = null, queuedAt = front, cancelRequested = false, note = note, attempts = attempts))
    }

    // ---- views ---------------------------------------------------------------------------

    /** Queue order (core.js `dlSortJobs`): running, then queued (oldest first), then the rest (newest first). */
    fun sorted(jobs: List<Job>): List<Job> {
        fun rank(j: Job) = when (j.state) {
            JobState.RUNNING -> 0
            JobState.QUEUED -> 1
            else -> 2
        }
        return jobs.sortedWith { a, b ->
            val r = rank(a) - rank(b)
            when {
                r != 0 -> r
                rank(a) == 1 -> a.queuedAt.compareTo(b.queuedAt)
                rank(a) == 0 -> (a.startedAt ?: 0).compareTo(b.startedAt ?: 0)
                else -> recent(b).compareTo(recent(a))
            }
        }
    }

    private fun recent(j: Job) = j.finishedAt ?: j.startedAt ?: j.createdAt

    /** Whole percent, or null while unknown (core.js `dlPercent`). */
    fun percent(j: Job): Int? = j.progress?.let { it.coerceIn(0f, 100f).toInt() }

    /** "Downloading 45%", "Connecting to Steam…", "Queued", "Cancelling…" (core.js `dlPhaseText`). */
    fun phaseText(j: Job): String {
        if (j.state == JobState.QUEUED) return "Queued"
        if (j.state != JobState.RUNNING) return LABELS.getValue(j.state)
        if (j.cancelRequested) return "Cancelling…"
        val pct = percent(j)
        if (j.phase == Phase.DOWNLOADING || (pct != null && pct > 0)) return "Downloading" + (pct?.let { " $it%" } ?: "…")
        return (j.phase ?: Phase.WAITING).text
    }

    /** 1-based place among the queued jobs, or null when [id] isn't queued. */
    fun position(q: QueueFile, id: Long): Int? {
        val queued = q.jobs.filter { it.state == JobState.QUEUED }.sortedBy { it.queuedAt }
        val i = queued.indexOfFirst { it.id == id }
        return if (i < 0) null else i + 1
    }

    fun activeCount(jobs: List<Job>): Int = jobs.count { it.state.active }

    /** "Clear finished" applies to these; needs-login jobs wait for the sign-in instead. */
    fun finishedCount(jobs: List<Job>): Int = jobs.count { it.state.finished }

    // ---- helpers -------------------------------------------------------------------------

    private fun put(q: QueueFile, j: Job): QueueFile {
        val i = q.jobs.indexOfFirst { it.id == j.id }
        return q.copy(jobs = if (i < 0) q.jobs + j else q.jobs.toMutableList().also { it[i] = j })
    }

    private fun order(q: QueueFile, jobs: List<Job>): List<Job> {
        val byId = jobs.associateBy { it.id }
        return q.jobs.map { byId.getValue(it.id) }
    }

    /** A new place at the end of the queue: never before an existing one, even if the clock went back. */
    private fun nextQueuedAt(q: QueueFile, now: Long): Long {
        val last = q.jobs.maxOfOrNull { it.queuedAt } ?: Long.MIN_VALUE
        return maxOf(now, if (last == Long.MIN_VALUE) now else last + 1)
    }

    /** No needs-login job left: nothing waits for the sign-in, so the queue runs again. */
    private fun settlePause(q: QueueFile): QueueFile =
        if (q.paused && q.jobs.none { it.state == JobState.NEEDS_LOGIN }) q.copy(paused = false, pauseReason = null, loginItem = null)
        else if (q.loginItem != null && q.job(q.loginItem)?.state != JobState.NEEDS_LOGIN) q.copy(loginItem = q.jobs.firstOrNull { it.state == JobState.NEEDS_LOGIN }?.id)
        else q
}
