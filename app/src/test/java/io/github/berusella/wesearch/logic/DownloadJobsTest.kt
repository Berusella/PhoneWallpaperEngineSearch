package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.logic.DownloadJobs.EnqueueResult
import io.github.berusella.wesearch.logic.DownloadJobs.RetryResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The queue's state machine (downloads.py `Manager`, core.js dl* helpers). */
class DownloadJobsTest {
    private fun snap(id: Long, title: String = "Item $id", size: Long? = 10_000_000) = JobSnapshot(id, title, "https://images.steamusercontent.com/ugc/$id/", size, "Scene")

    private fun created(r: EnqueueResult): QueueFile {
        assertTrue("expected Created, got $r", r is EnqueueResult.Created)
        return r.queue
    }

    private fun queueOf(vararg ids: Long): QueueFile {
        var q = QueueFile()
        ids.forEachIndexed { i, id -> q = created(DownloadJobs.enqueue(q, snap(id), 1_000L + i, completeOnDisk = false)) }
        return q
    }

    @Test
    fun enqueueAddsAtTheEndAndIsIdempotentWhileActive() {
        var q = queueOf(1, 2)
        assertEquals(listOf(1L, 2L), q.jobs.map { it.id })
        assertTrue(q.jobs.all { it.state == JobState.QUEUED && it.attempts == 0 })
        assertTrue(q.job(2)!!.queuedAt > q.job(1)!!.queuedAt)

        val again = DownloadJobs.enqueue(q, snap(1, "other title"), 5_000, completeOnDisk = false)
        assertTrue(again is EnqueueResult.AlreadyActive)
        assertSame(q, again.queue)

        q = DownloadJobs.start(q, 1, 0, 6_000)
        assertTrue(DownloadJobs.enqueue(q, snap(1), 7_000, completeOnDisk = true, force = true) is EnqueueResult.AlreadyActive)
    }

    @Test
    fun alreadyCompleteOnDiskIsNotQueuedUnlessForced() {
        val q = QueueFile()
        val r = DownloadJobs.enqueue(q, snap(5), 1_000, completeOnDisk = true)
        assertTrue(r is EnqueueResult.AlreadyDownloaded)
        assertTrue(r.queue.jobs.isEmpty())
        val forced = created(DownloadJobs.enqueue(q, snap(5), 1_000, completeOnDisk = true, force = true))
        assertEquals(JobState.QUEUED, forced.job(5)!!.state)
    }

    @Test
    fun aFinishedJobIsQueuedAgainWithItsHistory() {
        var q = queueOf(1)
        q = DownloadJobs.start(q, 1, 0, 2_000)
        q = DownloadJobs.finish(q, 1, Outcome(JobState.FAILED, "stall", "no progress"), 3_000)
        q = created(DownloadJobs.enqueue(q, snap(1, title = ""), 4_000, completeOnDisk = false))
        val j = q.job(1)!!
        assertEquals(JobState.QUEUED, j.state)
        assertEquals("Item 1", j.title) // a blank snapshot keeps the known title
        assertEquals(1, j.attempts)
        assertNull(j.error)
        assertNull(j.errorCode)
    }

    @Test
    fun startCountsAttemptsAndProgressOnlyMovesForward() {
        var q = DownloadJobs.start(queueOf(1), 1, 0, 2_000)
        val j = q.job(1)!!
        assertEquals(JobState.RUNNING, j.state)
        assertEquals(Phase.WAITING, j.phase)
        assertEquals(1, j.attempts)
        assertEquals(0, j.slot)
        q = DownloadJobs.progress(q, 1, 40f)
        q = DownloadJobs.progress(q, 1, 30f)
        assertEquals(40f, q.job(1)!!.progress)
        assertEquals(Phase.DOWNLOADING, q.job(1)!!.phase)
        q = DownloadJobs.progress(q, 1, 250f)
        assertEquals(100f, q.job(1)!!.progress)
        // Nothing moves a job that isn't running.
        val done = DownloadJobs.finish(q, 1, Outcome(JobState.DONE), 3_000)
        assertSame(done, DownloadJobs.progress(done, 1, 10f))
        assertSame(done, DownloadJobs.phase(done, 1, Phase.VERIFYING))
    }

    @Test
    fun cancelQueuedAtOnceRunningOnlyMarked() {
        var q = queueOf(1, 2)
        q = DownloadJobs.start(q, 1, 0, 2_000)
        q = DownloadJobs.cancel(q, 2, 3_000)
        assertEquals(JobState.CANCELLED, q.job(2)!!.state)
        assertEquals(3_000L, q.job(2)!!.finishedAt)
        q = DownloadJobs.cancel(q, 1, 3_000)
        assertEquals(JobState.RUNNING, q.job(1)!!.state)
        assertTrue(q.job(1)!!.cancelRequested)
        assertEquals("Cancelling…", DownloadJobs.phaseText(q.job(1)!!))
        q = DownloadJobs.finish(q, 1, Outcome(JobState.CANCELLED, "cancelled", DownloadJobs.Reasons.CANCELLED), 4_000)
        assertFalse(q.job(1)!!.cancelRequested)
        // Cancelling a finished job changes nothing.
        assertSame(q, DownloadJobs.cancel(q, 1, 5_000))
    }

    @Test
    fun retrySemantics() {
        var q = queueOf(1, 2, 3, 4, 5)
        for ((id, st) in listOf(1L to JobState.FAILED, 2L to JobState.CANCELLED, 3L to JobState.NOT_FOUND, 4L to JobState.NO_ACCESS, 5L to JobState.DONE)) {
            q = DownloadJobs.start(q, id, 0, 2_000)
            q = DownloadJobs.finish(q, id, Outcome(st, "x", "y"), 3_000)
        }
        for (id in 1L..4L) {
            val r = DownloadJobs.retry(q, id, 10_000 + id, hasLogin = true)
            assertTrue(r is RetryResult.Queued)
            q = r.queue
            assertEquals(JobState.QUEUED, q.job(id)!!.state)
        }
        // Retried jobs go to the end, in the order they were retried.
        assertEquals(listOf(1L, 2L, 3L, 4L), q.jobs.filter { it.state == JobState.QUEUED }.sortedBy { it.queuedAt }.map { it.id })
        assertTrue(DownloadJobs.retry(q, 5, 20_000, true) is RetryResult.NotRetryable)
        assertTrue(DownloadJobs.retry(q, 99, 20_000, true) is RetryResult.NotRetryable)
        // Active: nothing to do.
        assertSame(q, DownloadJobs.retry(q, 1, 20_000, true).queue)
    }

    @Test
    fun needsLoginPausesAndOnlyASignInResumes() {
        var q = queueOf(1, 2, 3)
        q = DownloadJobs.start(q, 1, 0, 2_000)
        q = DownloadJobs.finish(q, 1, Outcome(JobState.NEEDS_LOGIN, "token_rejected", "Steam rejected the saved login"), 3_000)
        assertTrue(q.paused)
        assertEquals(DownloadJobs.PAUSE_NEEDS_LOGIN, q.pauseReason)
        assertEquals(1L, q.loginItem)
        // Paused: nothing starts, and the other jobs stay queued.
        assertNull(DownloadJobs.next(q, 1, emptySet()))
        assertEquals(JobState.QUEUED, q.job(2)!!.state)
        // Retry without a login changes nothing.
        assertTrue(DownloadJobs.retry(q, 1, 4_000, hasLogin = false) is RetryResult.NeedsSignIn)
        // Retry with a login resumes everything; so does resume().
        val viaRetry = DownloadJobs.retry(q, 1, 4_000, hasLogin = true).queue
        assertFalse(viaRetry.paused)
        q = DownloadJobs.resume(q, 4_000)
        assertFalse(q.paused)
        assertNull(q.loginItem)
        assertEquals(JobState.QUEUED, q.job(1)!!.state)
        assertEquals(DownloadJobs.Reasons.AFTER_SIGN_IN, q.job(1)!!.note)
        assertEquals(viaRetry.jobs.map { it.state }, q.jobs.map { it.state })
        // The interrupted job runs after the ones that were waiting already.
        assertEquals(2L, DownloadJobs.next(q, 1, emptySet()))
    }

    @Test
    fun removingTheLastNeedsLoginJobUnpauses() {
        var q = queueOf(1, 2)
        q = DownloadJobs.start(q, 1, 0, 2_000)
        q = DownloadJobs.finish(q, 1, Outcome(JobState.NEEDS_LOGIN, "no_login", "x"), 3_000)
        assertTrue(q.paused)
        q = DownloadJobs.remove(q, 1)!!
        assertFalse(q.paused)
        assertEquals(2L, DownloadJobs.next(q, 1, emptySet()))
    }

    @Test
    fun removeRefusesRunningAndClearFinishedKeepsActiveAndNeedsLogin() {
        var q = queueOf(1, 2, 3, 4, 5, 6)
        q = DownloadJobs.start(q, 1, 0, 2_000)
        assertNull(DownloadJobs.remove(q, 1))
        for ((id, st) in listOf(3L to JobState.DONE, 4L to JobState.FAILED, 5L to JobState.NEEDS_LOGIN, 6L to JobState.CANCELLED)) {
            q = DownloadJobs.start(q, id, 1, 2_000)
            q = DownloadJobs.finish(q, id, Outcome(st), 3_000)
        }
        assertEquals(3, DownloadJobs.finishedCount(q.jobs))
        q = DownloadJobs.clearFinished(q)
        assertEquals(listOf(1L, 2L, 5L), q.jobs.map { it.id })
        assertTrue(q.paused) // the needs-login job still waits
    }

    @Test
    fun recoveryPutsRunningJobsBackAtTheFront() {
        var q = queueOf(1, 2, 3)
        q = DownloadJobs.start(q, 2, 0, 5_000)
        q = DownloadJobs.progress(q, 2, 37f)
        q = DownloadJobs.cancel(q, 2, 5_500) // a cancel that never finished: forgotten
        val r = DownloadJobs.recover(q)
        val j = r.job(2)!!
        assertEquals(JobState.QUEUED, j.state)
        assertEquals(1, j.attempts) // the interrupted attempt counts
        assertNull(j.slot)
        assertFalse(j.cancelRequested)
        assertEquals(DownloadJobs.Reasons.INTERRUPTED, j.note)
        assertEquals(2L, DownloadJobs.next(r, 1, emptySet()))
        assertEquals(listOf(2L, 1L, 3L), r.jobs.sortedBy { it.queuedAt }.map { it.id })
        // Nothing running: unchanged apart from stale cancel flags.
        assertEquals(queueOf(1, 2), DownloadJobs.recover(queueOf(1, 2)))
    }

    @Test
    fun recoveryAcrossAJsonRoundTrip() {
        var q = queueOf(1, 2)
        q = DownloadJobs.start(q, 1, 0, 5_000)
        q = DownloadJobs.log(q, 1, "chunk 10%")
        val text = JsonStore.JSON.encodeToString(QueueFile.serializer(), q)
        val back = JsonStore.JSON.decodeFromString(QueueFile.serializer(), text)
        assertEquals(q, back)
        assertTrue(text.contains("\"running\""))
        assertEquals(JobState.QUEUED, DownloadJobs.recover(back).job(1)!!.state)
        // An unknown state from a newer version reads as failed instead of breaking the file.
        val odd = JsonStore.JSON.decodeFromString(QueueFile.serializer(), text.replace("\"running\"", "\"paused_forever\""))
        assertEquals(JobState.FAILED, odd.job(1)!!.state)
    }

    @Test
    fun nextRespectsTheLimitAndOrder() {
        var q = queueOf(1, 2, 3)
        assertEquals(1L, DownloadJobs.next(q, 1, emptySet()))
        assertNull(DownloadJobs.next(q, 1, setOf(1L)))
        assertEquals(2L, DownloadJobs.next(q, 2, setOf(1L)))
        q = DownloadJobs.cancel(q, 1, 2_000)
        assertEquals(2L, DownloadJobs.next(q, 1, emptySet()))
    }

    @Test
    fun sortOrderMatchesDlSortJobs() {
        var q = queueOf(1, 2, 3, 4, 5)
        q = DownloadJobs.start(q, 3, 0, 10_000)
        q = DownloadJobs.start(q, 4, 0, 11_000)
        q = DownloadJobs.finish(q, 4, Outcome(JobState.DONE), 12_000)
        q = DownloadJobs.start(q, 5, 0, 13_000)
        q = DownloadJobs.finish(q, 5, Outcome(JobState.FAILED), 14_000)
        // running, queued oldest first, then the rest newest first
        assertEquals(listOf(3L, 1L, 2L, 5L, 4L), DownloadJobs.sorted(q.jobs).map { it.id })
    }

    @Test
    fun phaseTextsAndLabels() {
        var q = DownloadJobs.start(queueOf(1), 1, 0, 1_000)
        assertEquals("Waiting…", DownloadJobs.phaseText(q.job(1)!!))
        q = DownloadJobs.phase(q, 1, Phase.CONNECTING)
        assertEquals("Connecting to Steam…", DownloadJobs.phaseText(q.job(1)!!))
        q = DownloadJobs.phase(q, 1, Phase.SIGNING_IN)
        assertEquals("Signing in…", DownloadJobs.phaseText(q.job(1)!!))
        q = DownloadJobs.phase(q, 1, Phase.READING_ITEM)
        assertEquals("Reading item…", DownloadJobs.phaseText(q.job(1)!!))
        q = DownloadJobs.phase(q, 1, Phase.DOWNLOADING)
        assertEquals("Downloading…", DownloadJobs.phaseText(q.job(1)!!))
        q = DownloadJobs.progress(q, 1, 45.9f)
        assertEquals("Downloading 45%", DownloadJobs.phaseText(q.job(1)!!))
        assertEquals(45, DownloadJobs.percent(q.job(1)!!))
        assertEquals("Queued", DownloadJobs.phaseText(queueOf(2).job(2)!!))
        for (s in JobState.entries) assertTrue(DownloadJobs.LABELS.containsKey(s))
        val nl = DownloadJobs.finish(q, 1, Outcome(JobState.NEEDS_LOGIN), 2_000)
        assertEquals("Needs sign-in", DownloadJobs.phaseText(nl.job(1)!!))
    }

    @Test
    fun positionAndCounts() {
        var q = queueOf(1, 2, 3)
        q = DownloadJobs.start(q, 1, 0, 2_000)
        assertNull(DownloadJobs.position(q, 1))
        assertEquals(1, DownloadJobs.position(q, 2))
        assertEquals(2, DownloadJobs.position(q, 3))
        assertEquals(3, DownloadJobs.activeCount(q.jobs))
    }

    @Test
    fun logKeepsTheLastLines() {
        var q = DownloadJobs.start(queueOf(1), 1, 0, 1_000)
        repeat(40) { q = DownloadJobs.log(q, 1, "line $it") }
        assertEquals(DownloadJobs.LOG_LINES, q.job(1)!!.log.size)
        assertEquals("line 39", q.job(1)!!.log.last())
        assertEquals(400, DownloadJobs.log(q, 1, "x".repeat(1000)).job(1)!!.log.last().length)
    }

    @Test
    fun timeoutRule() {
        assertEquals(600L, DownloadJobs.autoTimeoutSec(null))
        assertEquals(600L, DownloadJobs.autoTimeoutSec(0))
        assertEquals(600L, DownloadJobs.autoTimeoutSec(10_000_000)) // 100 s at 100 KB/s
        assertEquals(2477L, DownloadJobs.autoTimeoutSec(247_733_830))
        assertEquals(4 * 3600L, DownloadJobs.autoTimeoutSec(5_000_000_000))
    }

    @Test
    fun spaceRule() {
        assertEquals(50_000_000L + 12_000_000L, DownloadJobs.spaceNeeded(10_000_000, 0))
        assertEquals(50_000_000L, DownloadJobs.spaceNeeded(null, 0))
        assertEquals(0L, DownloadJobs.spaceNeeded(10_000_000, 100_000_000)) // already on disk
        // Review 1, B-L7: an invented size near Long.MAX_VALUE must not wrap around to "nothing needed".
        assertEquals(Long.MAX_VALUE, DownloadJobs.spaceNeeded(9_200_000_000_000_000_000, 0))
        assertEquals(Long.MAX_VALUE, DownloadJobs.spaceNeeded(Long.MAX_VALUE, 0))
        assertEquals(50_000_000L, DownloadJobs.spaceNeeded(-5, 0))
    }

    @Test
    fun detailsFillTheTitleOnlyWhenMissingAndSteamsSizeWins() {
        var q = created(DownloadJobs.enqueue(QueueFile(), JobSnapshot(7), 1_000, false))
        q = DownloadJobs.details(q, 7, "From Steam", 123)
        assertEquals("From Steam", q.job(7)!!.title)
        assertEquals(123L, q.job(7)!!.fileSize)
        q = DownloadJobs.details(q, 7, "Other", 456)
        assertEquals("From Steam", q.job(7)!!.title)
        // Review 1, B-L7: Steam's size replaces the snapshot's (a stale tile or an edited favorite).
        assertEquals(456L, q.job(7)!!.fileSize)
        q = DownloadJobs.details(q, 7, null, null)
        assertEquals(456L, q.job(7)!!.fileSize)
    }

    @Test
    fun requeueFrontAfterAndroidStopsTheWork() {
        var q = queueOf(1, 2)
        q = DownloadJobs.start(q, 2, 0, 3_000)
        q = DownloadJobs.requeueFront(q, 2, DownloadJobs.Reasons.SUSPENDED)
        assertEquals(2L, DownloadJobs.next(q, 1, emptySet()))
        assertEquals(DownloadJobs.Reasons.SUSPENDED, q.job(2)!!.note)
    }
}
