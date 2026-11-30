package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobSnapshot
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.QueueFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import weworkshop.steam.WorkshopItem

/** What the detail screen's download box shows for one item. */
sealed interface DlButton {
    data object Ready : DlButton

    /** No saved Steam login: the button leads to Settings -> Account. */
    data object NeedsSignIn : DlButton

    /** All files access is missing: the button leads to that setting. */
    data object NeedsStorage : DlButton

    /** Waiting in the queue: [position] 1 = next. [paused]: the queue waits for a sign-in. */
    data class Queued(val position: Int, val paused: Boolean) : DlButton

    /** [percent] is null until the depot download reports progress; [stage] says what happens meanwhile. */
    data class Running(val stage: String, val percent: Int?, val cancelling: Boolean) : DlButton

    /** On the phone: [path] is what to import (a Scene's folder, a Video's file). */
    data class Done(val path: String, val bytes: Long, val files: Int, val note: String? = null) : DlButton

    /** An earlier download of this item is on the phone but not complete: Resume. */
    data object Incomplete : DlButton

    /** The last run ended without the files: [needsSignIn] for a needs-login job. */
    data class Failed(val reason: String, val cancelled: Boolean, val needsSignIn: Boolean = false) : DlButton
}

/** What a tap on Download (or Retry, Resume) led to; the screen says it in a toast. */
enum class StartResult { QUEUED, QUEUED_PAUSED, ALREADY_QUEUED, ALREADY_DOWNLOADED, NEEDS_SIGN_IN, NEEDS_STORAGE }

/** The detail screen's view of downloads, backed by the queue ([QueueButtons]). */
interface DownloadButtonSource {
    /** The box's state for [itemId], updated as the download moves on. */
    fun button(itemId: Long): Flow<DlButton>

    /** Queues a download of [item]; says why not when it can't. */
    fun start(item: WorkshopItem): StartResult

    fun cancel(itemId: Long)
}

/** Pure parts, unit-tested (core.js `dlButtonModel`). */
object DlButtons {
    /**
     * The item's own job or folder first: queued or running, complete on disk, a needs-login or
     * failed job, an incomplete folder. Otherwise Download, unless a sign-in or All files access
     * is missing.
     */
    fun model(
        job: Job?,
        entry: LibraryEntry?,
        queue: QueueFile,
        hasLogin: Boolean,
        storageGranted: Boolean,
    ): DlButton {
        if (job != null && job.state == JobState.QUEUED) return DlButton.Queued(DownloadJobs.position(queue, job.id) ?: 1, queue.paused)
        if (job != null && job.state == JobState.RUNNING) {
            val stage = if (job.cancelRequested) "Cancelling" else (job.phase?.text ?: "Starting").trimEnd('…')
            return DlButton.Running(stage, DownloadJobs.percent(job), job.cancelRequested)
        }
        if (entry != null && entry.complete) {
            return DlButton.Done(entry.importPath ?: entry.dirPath, entry.size, job?.files ?: 0, entry.phoneNote)
        }
        if (job != null && job.state == JobState.NEEDS_LOGIN) {
            return DlButton.Failed(job.error ?: DownloadJobs.Reasons.NO_LOGIN, cancelled = false, needsSignIn = true)
        }
        if (job != null && job.state in setOf(JobState.FAILED, JobState.CANCELLED, JobState.NOT_FOUND, JobState.NO_ACCESS)) {
            return DlButton.Failed(job.error ?: DownloadJobs.LABELS.getValue(job.state), cancelled = job.state == JobState.CANCELLED)
        }
        if (!hasLogin) return DlButton.NeedsSignIn
        if (!storageGranted) return DlButton.NeedsStorage
        if (entry != null) return DlButton.Incomplete
        return DlButton.Ready
    }

    /** What a tap does before anything is queued: the same checks in the same order. */
    fun startCheck(hasLogin: Boolean, storageGranted: Boolean): StartResult? = when {
        !hasLogin -> StartResult.NEEDS_SIGN_IN
        !storageGranted -> StartResult.NEEDS_STORAGE
        else -> null
    }

    /** "Downloading 45%", "Connecting to Steam…", "Cancelling…". */
    fun runningLabel(b: DlButton.Running): String = when {
        b.cancelling -> "Cancelling…"
        b.percent != null -> "Downloading ${b.percent}%"
        else -> b.stage.trimEnd('.', '…') + "…"
    }

    /** "Queued, next" / "Queued, 3rd in line" / "Queued, paused until you sign in". */
    fun queuedLabel(b: DlButton.Queued): String = when {
        b.paused -> "Queued · paused until you sign in"
        b.position <= 1 -> "Queued · next"
        else -> "Queued · ${b.position} in line"
    }

    fun snapshot(item: WorkshopItem) = JobSnapshot(
        id = item.id,
        title = item.title,
        previewUrl = item.previewUrl.takeIf { it.startsWith("https://") },
        fileSize = item.fileSize.takeIf { it > 0 },
        type = item.type,
    )
}

/** [DownloadButtonSource] over the queue and the library. */
class QueueButtons(
    private val queue: DownloadQueue,
    private val library: LibraryScanner,
    private val hasLogin: StateFlow<Boolean>,
    private val storageGranted: StateFlow<Boolean>,
) : DownloadButtonSource {
    override fun button(itemId: Long): Flow<DlButton> =
        combine(queue.state, library.state, hasLogin, storageGranted) { q, lib, h, s ->
            DlButtons.model(q.job(itemId), lib.entry(itemId), q, h, s)
        }.distinctUntilChanged()

    override fun start(item: WorkshopItem): StartResult {
        DlButtons.startCheck(hasLogin.value, storageGranted.value)?.let { return it }
        return enqueue(DlButtons.snapshot(item))
    }

    /** Also "Add by ID" and Resume in the Downloads tab: no sign-in check, the queue's preflight does it. */
    fun enqueue(snap: JobSnapshot, force: Boolean = false): StartResult {
        val r = queue.enqueue(snap, force)
        if (r is DownloadJobs.EnqueueResult.Created || r is DownloadJobs.EnqueueResult.AlreadyActive) library.rescanSoon()
        return when (r) {
            is DownloadJobs.EnqueueResult.AlreadyActive -> StartResult.ALREADY_QUEUED
            is DownloadJobs.EnqueueResult.AlreadyDownloaded -> StartResult.ALREADY_DOWNLOADED
            // Without a login the job pauses the queue as soon as it starts: say so now.
            is DownloadJobs.EnqueueResult.Created -> if (r.queue.paused || !hasLogin.value) StartResult.QUEUED_PAUSED else StartResult.QUEUED
        }
    }

    override fun cancel(itemId: Long) = queue.cancel(itemId)

    companion object {
        fun toast(r: StartResult): String? = when (r) {
            StartResult.QUEUED -> "Download queued"
            StartResult.QUEUED_PAUSED -> "Queued. Downloads are paused until you sign in to Steam."
            StartResult.ALREADY_QUEUED -> "Already in the queue"
            StartResult.ALREADY_DOWNLOADED -> "Already downloaded"
            StartResult.NEEDS_SIGN_IN, StartResult.NEEDS_STORAGE -> null
        }
    }
}
