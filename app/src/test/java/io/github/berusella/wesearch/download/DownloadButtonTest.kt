package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobSnapshot
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.Outcome
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.logic.QueueFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The detail screen's download box from the queue and the folder (core.js `dlButtonModel`). */
class DownloadButtonTest {
    private val id = 2717470446L

    private fun entry(state: LibraryEntry.State) = LibraryEntry(
        id, "T", "Video", state, "a.mp4", false, "/d/$id", "/d/$id/a.mp4", null, 10_534_712, 1, null,
    )

    private fun q(vararg ids: Long): QueueFile {
        var q = QueueFile()
        ids.forEachIndexed { i, x ->
            q = DownloadJobs.enqueue(q, JobSnapshot(x, "Item $x"), 1_000L + i, false).queue
        }
        return q
    }

    private fun model(queue: QueueFile, entry: LibraryEntry? = null, login: Boolean = true, storage: Boolean = true) =
        DlButtons.model(queue.job(id), entry, queue, login, storage)

    @Test
    fun idleGoesThroughSignInThenStorage() {
        val none = QueueFile()
        assertEquals(DlButton.NeedsSignIn, model(none, login = false, storage = false))
        assertEquals(DlButton.NeedsSignIn, model(none, login = false))
        assertEquals(DlButton.NeedsStorage, model(none, storage = false))
        assertEquals(DlButton.Ready, model(none))
    }

    @Test
    fun queuedShowsItsPlaceAndThePause() {
        var queue = q(1, 2, id)
        assertEquals(DlButton.Queued(3, paused = false), model(queue, login = false))
        queue = DownloadJobs.pauseForLogin(queue, null)
        assertEquals(DlButton.Queued(3, paused = true), model(queue))
        assertEquals("Queued · paused until you sign in", DlButtons.queuedLabel(DlButton.Queued(3, true)))
        assertEquals("Queued · next", DlButtons.queuedLabel(DlButton.Queued(1, false)))
        assertEquals("Queued · 3 in line", DlButtons.queuedLabel(DlButton.Queued(3, false)))
    }

    @Test
    fun runningShowsPhaseThenPercentThenCancelling() {
        var queue = DownloadJobs.start(q(id), id, 0, 2_000)
        assertEquals(DlButton.Running("Waiting", null, false), model(queue))
        queue = DownloadJobs.phase(queue, id, Phase.CONNECTING)
        val connecting = model(queue) as DlButton.Running
        assertEquals("Connecting to Steam…", DlButtons.runningLabel(connecting))
        queue = DownloadJobs.progress(queue, id, 45.6f)
        assertEquals(DlButton.Running("Downloading", 45, false), model(queue))
        queue = DownloadJobs.cancel(queue, id, 3_000)
        val c = model(queue) as DlButton.Running
        assertEquals(true, c.cancelling)
        assertEquals("Cancelling…", DlButtons.runningLabel(c))
    }

    @Test
    fun completeOnDiskWinsOverOldJobsAndChecks() {
        val done = DownloadJobs.finish(DownloadJobs.start(q(id), id, 0, 1), id, Outcome(JobState.DONE, files = 14), 2)
        assertEquals(DlButton.Done("/d/$id/a.mp4", 10_534_712, 14), model(done, entry(LibraryEntry.State.COMPLETE), login = false))
        // Found on disk (downloaded by the web app) counts as done.
        assertEquals(DlButton.Done("/d/$id/a.mp4", 10_534_712, 0), model(QueueFile(), entry(LibraryEntry.State.FOUND_ON_DISK)))
        // A job that says done but no folder (deleted elsewhere): Download again.
        assertEquals(DlButton.Ready, model(done))
    }

    @Test
    fun failedNeedsLoginAndIncomplete() {
        val failed = DownloadJobs.finish(DownloadJobs.start(q(id), id, 0, 1), id, Outcome(JobState.FAILED, "stall", "No progress"), 2)
        assertEquals(DlButton.Failed("No progress", cancelled = false), model(failed, entry(LibraryEntry.State.INCOMPLETE)))
        val cancelled = DownloadJobs.cancel(q(id), id, 2)
        assertEquals(DlButton.Failed(DownloadJobs.Reasons.CANCELLED_QUEUED, cancelled = true), model(cancelled))
        val nl = DownloadJobs.finish(DownloadJobs.start(q(id), id, 0, 1), id, Outcome(JobState.NEEDS_LOGIN, "no_login", "Sign in"), 2)
        assertEquals(DlButton.Failed("Sign in", cancelled = false, needsSignIn = true), model(nl, login = false))
        // No job, an unfinished folder: Resume (after the usual checks).
        assertEquals(DlButton.Incomplete, model(QueueFile(), entry(LibraryEntry.State.INCOMPLETE)))
        assertEquals(DlButton.NeedsSignIn, model(QueueFile(), entry(LibraryEntry.State.INCOMPLETE), login = false))
    }

    @Test
    fun startChecksAndToasts() {
        assertEquals(StartResult.NEEDS_SIGN_IN, DlButtons.startCheck(hasLogin = false, storageGranted = false))
        assertEquals(StartResult.NEEDS_STORAGE, DlButtons.startCheck(hasLogin = true, storageGranted = false))
        assertNull(DlButtons.startCheck(hasLogin = true, storageGranted = true))
        assertEquals("Download queued", QueueButtons.toast(StartResult.QUEUED))
        assertEquals("Already downloaded", QueueButtons.toast(StartResult.ALREADY_DOWNLOADED))
        assertNull(QueueButtons.toast(StartResult.NEEDS_SIGN_IN))
    }

    @Test
    fun snapshotKeepsOnlySteamPreviews() {
        val item = weworkshop.steam.WorkshopItem(
            id = 5, title = "T", previewUrl = "/storage/emulated/0/Download/WE-Workshop/5/preview.gif", type = "Scene",
            ageRating = null, category = null, tags = emptyList(), fileSize = 0, subscriptions = 0, lifetimeSubscriptions = 0,
            favorited = 0, views = 0, score = null, votesUp = null, votesDown = null, timeCreated = 0, timeUpdated = 0,
            creatorId = 0, creatorName = null, shortDescription = "",
        )
        val s = DlButtons.snapshot(item)
        assertNull(s.previewUrl)
        assertNull(s.fileSize)
        assertEquals("https://x/", DlButtons.snapshot(item.copy(previewUrl = "https://x/")).previewUrl)
        assertEquals(Job(id = 1).state, JobState.FAILED) // the default for unknown states read from disk
    }
}
