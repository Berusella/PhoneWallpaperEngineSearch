package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.JobSnapshot
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.QueueFile
import io.github.berusella.wesearch.steam.NotSignedInException
import io.github.berusella.wesearch.steam.SteamOfflineException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import weworkshop.steam.WorkshopDownloader.Result as DownloadResult

/** A session the test scripts; [loginId] says which slot it belongs to. */
class FakeSession(override val loginId: Int, private val env: FakeEnv) : DlSession {
    override var alive = true

    override suspend fun itemInfo(id: Long): ItemInfo? {
        env.infoCalls += id
        return env.infos[id] ?: ItemInfo(ItemInfo.Status.OK, "Steam title $id", WorkshopPaths.WALLPAPER_ENGINE_APP_ID, 5_000_000)
    }

    override suspend fun download(
        id: Long,
        dir: File,
        stallSec: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
        log: (String) -> Unit,
    ): DownloadResult {
        env.downloadCalls += id
        env.enter(loginId)
        try {
            return env.script(this, id, dir, isCancelled, onProgress)
        } finally {
            env.leave(loginId)
        }
    }
}

/** Steam, storage and the media scanner, scripted; nothing touches the network. */
class FakeEnv : DownloadEnv {
    var login = true
    var storage: String? = null
    var free: Long? = null
    var offline = false
    var rejectLogin = false
    val infos = HashMap<Long, ItemInfo?>()
    val sessions = mutableListOf<FakeSession>()
    val infoCalls = mutableListOf<Long>()
    val downloadCalls = mutableListOf<Long>()
    val scanned = mutableListOf<String>()
    private val inUse = mutableListOf<Int>()
    var maxConcurrent = 0
    var sharedLoginId = false

    /** Called with the files handed to the media scanner (after the complete marker is written). */
    var onMediaScan: () -> Unit = {}

    /** Like withContext: a cancelled caller gets CancellationException when the block returns. */
    var checkCancelAfterBlock = false

    /** Default: writes a small Video item and succeeds. */
    var script: suspend FakeSession.(Long, File, () -> Boolean, (Float) -> Unit) -> DownloadResult = { id, dir, _, progress ->
        writeVideo(dir, id)
        progress(0.5f)
        progress(1f)
        DownloadResult.Done(3, 3_000)
    }

    fun enter(loginId: Int) {
        if (loginId in inUse) sharedLoginId = true
        inUse += loginId
        maxConcurrent = maxOf(maxConcurrent, inUse.size)
    }

    fun leave(loginId: Int) {
        inUse.remove(loginId)
    }

    override fun hasLogin() = login
    override fun storageProblem(root: File) = storage
    override fun freeBytes(root: File) = free

    override suspend fun <T> withSession(slot: Int, block: suspend (DlSession) -> T): T {
        if (rejectLogin) throw NotSignedInException("Steam rejected the saved login (Expired). Sign in again.")
        if (offline) throw SteamOfflineException("Can't reach Steam (no answer)")
        val s = FakeSession(0x57450002 + slot, this)
        sessions += s
        val r = block(s)
        if (checkCancelAfterBlock) currentCoroutineContext().ensureActive()
        return r
    }

    override fun mediaScan(files: List<File>) {
        scanned += files.map { it.name }
        onMediaScan()
    }

    companion object {
        fun writeVideo(dir: File, id: Long) {
            dir.mkdirs()
            File(dir, "project.json").writeText("""{"title": "Project $id", "type": "video", "file": "clip $id.mp4", "preview": "preview.jpg"}""")
            File(dir, "clip $id.mp4").writeBytes(ByteArray(2_000))
            File(dir, "preview.jpg").writeBytes(ByteArray(500))
            File(dir, ".DepotDownloader").mkdirs()
            File(dir, ".DepotDownloader/depot.config").writeText("{}")
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadQueueTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_764_460_800_000L
    private val lines = mutableListOf<String>()
    private val running = mutableListOf<Boolean>()

    private fun root() = File(tmp.root, "WE-Workshop").also { it.mkdirs() }
    private fun store() = JsonStore(File(tmp.root, "jobs.json"), QueueFile.serializer())

    private fun TestScope.queue(
        env: FakeEnv,
        concurrency: Int = 1,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
        timeout: Long? = null,
        open: Boolean = true,
    ): DownloadQueue {
        val q = DownloadQueue(
            scope = scope,
            store = store(),
            env = env,
            root = ::root,
            clock = { now++ },
            log = { lines += it },
            concurrency = { concurrency },
            timeoutSec = { s -> timeout ?: DownloadJobs.autoTimeoutSec(s) },
            onRunningChanged = { running += it },
        )
        q.load()
        if (open) q.setAppOpened()
        return q
    }

    private fun snap(id: Long) = JobSnapshot(id, "Item $id", "https://images.steamusercontent.com/ugc/$id/", 2_000, "Video")

    private fun DownloadQueue.state(id: Long) = state.value.job(id)?.state

    @Test
    fun successWritesTheCompleteMarkerAndScansTheFiles() = runTest {
        val env = FakeEnv()
        val q = queue(env)
        q.enqueue(snap(11))
        advanceUntilIdle()
        val j = q.state.value.job(11)!!
        assertEquals(JobState.DONE, j.state)
        assertEquals(100f, j.progress)
        assertEquals(1, j.attempts)
        assertNull(j.error) // a Video: no phone note
        val marker = File(root(), "11/${ItemFolder.MARKER}").readText()
        assertTrue(marker, marker.contains("\"title\": \"Item 11\",\n \"state\": \"complete\","))
        assertTrue(marker, marker.contains("\"video\": \"clip 11.mp4\",\n \"preview\": \"preview.jpg\","))
        assertTrue(marker, marker.contains("\"type\": \"Video\","))
        assertEquals(listOf("clip 11.mp4", "preview.jpg", "project.json").sorted(), env.scanned.sorted())
        assertEquals(listOf(true, false), running)
        // Saved: a new queue reads the finished job back.
        val again = store().read()!!
        assertEquals(JobState.DONE, again.job(11)!!.state)
        // The library calls it complete; enqueueing it again says so.
        assertEquals(LibraryEntry.State.COMPLETE, ItemFolder.open(root(), 11)!!.read(j)!!.state)
        assertTrue(q.enqueue(snap(11)) is DownloadJobs.EnqueueResult.AlreadyDownloaded)
    }

    @Test
    fun notSignedInGoesToNeedsLoginWithoutContactingSteamAndPauses() = runTest {
        val env = FakeEnv().apply { login = false }
        val q = queue(env)
        q.enqueue(snap(21))
        q.enqueue(snap(22))
        advanceUntilIdle()
        assertEquals(JobState.NEEDS_LOGIN, q.state(21))
        assertEquals("no_login", q.state.value.job(21)!!.errorCode)
        assertEquals(JobState.QUEUED, q.state(22)) // paused: the next one waits
        assertTrue(q.state.value.paused)
        assertTrue(env.sessions.isEmpty())
        assertTrue(env.downloadCalls.isEmpty())
        assertFalse(File(root(), "21").exists())
        // A later item is queued but paused too.
        val r = q.enqueue(snap(23))
        assertTrue((r as DownloadJobs.EnqueueResult.Created).queue.paused)
        // Retry without a login changes nothing; after a sign-in, resume runs all three.
        assertTrue(q.retry(21) is DownloadJobs.RetryResult.NeedsSignIn)
        env.login = true
        q.resume()
        advanceUntilIdle()
        assertEquals(listOf(JobState.DONE, JobState.DONE, JobState.DONE), listOf(21L, 22L, 23L).map { q.state(it) })
        assertFalse(q.state.value.paused)
    }

    @Test
    fun notFoundAndNoAccessComeFromTheItemDetails() = runTest {
        val env = FakeEnv()
        env.infos[31] = ItemInfo(ItemInfo.Status.NOT_FOUND, null, 0, null, "FileNotFound")
        env.infos[32] = ItemInfo(ItemInfo.Status.NO_ACCESS, null, 0, null, "AccessDenied")
        env.infos[33] = ItemInfo(ItemInfo.Status.OK, "Some game's item", 480, 1_000)
        val q = queue(env)
        listOf(31L, 32L, 33L).forEach { q.enqueue(snap(it)) }
        advanceUntilIdle()
        assertEquals(JobState.NOT_FOUND, q.state(31))
        assertEquals(DownloadJobs.Reasons.NOT_FOUND, q.state.value.job(31)!!.error)
        assertEquals(JobState.NO_ACCESS, q.state(32))
        assertEquals(JobState.FAILED, q.state(33))
        assertEquals("wrong_app", q.state.value.job(33)!!.errorCode)
        assertTrue(env.downloadCalls.isEmpty())
        assertFalse(File(root(), "31").exists())
        assertFalse(q.state.value.paused)
    }

    @Test
    fun stallAndDownloaderErrorsFailRetryably() = runTest {
        val env = FakeEnv()
        env.script = { id, dir, _, _ ->
            File(dir, "partial.bin").writeBytes(ByteArray(10))
            when (id) {
                41L -> DownloadResult.Stalled(120, "Timeout")
                42L -> DownloadResult.NoAccess("Depot 431961 is not available from this account.")
                44L -> DownloadResult.NotFound("Unable to locate manifest ID for published file 44")
                45L -> DownloadResult.Stalled(120, null)
                else -> DownloadResult.Failed("a file could not be read or written: disk full")
            }
        }
        val q = queue(env)
        listOf(41L, 42L, 43L, 44L, 45L).forEach { q.enqueue(snap(it)) }
        advanceUntilIdle()
        val stall = q.state.value.job(41)!!
        assertEquals(JobState.FAILED, stall.state)
        assertEquals("stall", stall.errorCode)
        assertEquals("No progress for 2 minutes (last error: Timeout). Retry resumes where it left off.", stall.error)
        assertEquals(JobState.NO_ACCESS, q.state(42))
        assertEquals("no_access", q.state.value.job(42)!!.errorCode)
        assertEquals(DownloadJobs.Reasons.NO_ACCESS, q.state.value.job(42)!!.error)
        assertEquals("download", q.state.value.job(43)!!.errorCode)
        assertEquals("The download failed: a file could not be read or written: disk full. Retry resumes where it left off.", q.state.value.job(43)!!.error)
        assertEquals(JobState.NOT_FOUND, q.state(44))
        assertEquals(DownloadJobs.Reasons.NOT_FOUND, q.state.value.job(44)!!.error)
        assertEquals("No progress for 2 minutes (Steam stopped sending). Retry resumes where it left off.", q.state.value.job(45)!!.error)
        // The incomplete marker stays: the Downloaded list offers Resume.
        assertTrue(File(root(), "41/${ItemFolder.MARKER}").readText().contains("\"state\": \"incomplete\""))
        assertEquals(LibraryEntry.State.INCOMPLETE, ItemFolder.open(root(), 41)!!.read(stall)!!.state)
        // Retry runs it again, and this time it works.
        env.script = { id, dir, _, _ -> FakeEnv.writeVideo(dir, id); DownloadResult.Done(3, 3_000) }
        assertTrue(q.retry(41) is DownloadJobs.RetryResult.Queued)
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(41))
        assertEquals(2, q.state.value.job(41)!!.attempts)
    }

    @Test
    fun overallTimeoutFailsWithAClearReason() = runTest {
        val env = FakeEnv()
        env.script = { _, _, isCancelled, _ ->
            now += 61_000
            if (isCancelled()) DownloadResult.Cancelled else DownloadResult.Failed("unexpected")
        }
        val q = queue(env, timeout = 60)
        q.enqueue(snap(51))
        advanceUntilIdle()
        val j = q.state.value.job(51)!!
        assertEquals(JobState.FAILED, j.state)
        assertEquals("timeout", j.errorCode)
        assertEquals("Timed out after 1 min. Retry resumes where it left off.", j.error)
    }

    @Test
    fun cancelWhileQueuedAndWhileRunning() = runTest {
        val env = FakeEnv()
        lateinit var q: DownloadQueue
        env.script = { id, dir, isCancelled, progress ->
            File(dir, "big.mp4").writeBytes(ByteArray(100))
            progress(0.3f)
            q.cancel(id) // the user taps Cancel mid-download
            q.cancel(62) // and the queued one
            var waited = 0
            while (!isCancelled() && waited++ < 100) delay(1_000)
            DownloadResult.Cancelled
        }
        q = queue(env)
        q.enqueue(snap(61))
        q.enqueue(snap(62))
        advanceUntilIdle()
        val a = q.state.value.job(61)!!
        assertEquals(JobState.CANCELLED, a.state)
        assertEquals(DownloadJobs.Reasons.CANCELLED, a.error)
        assertTrue("files are kept for Resume", File(root(), "61/big.mp4").exists())
        val b = q.state.value.job(62)!!
        assertEquals(JobState.CANCELLED, b.state)
        assertEquals(0, b.attempts)
        assertEquals(listOf(61L), env.downloadCalls)
    }

    /** 2B-L3: a Cancel after the complete marker (it surfaces as CancellationException leaving the session) leaves the job DONE. */
    @Test
    fun aCancelAfterTheCompleteMarkerLeavesTheJobDone() = runTest {
        val env = FakeEnv().apply { checkCancelAfterBlock = true }
        val q = queue(env)
        env.onMediaScan = { q.cancel(81) }
        q.enqueue(snap(81))
        advanceUntilIdle()
        val j = q.state.value.job(81)!!
        assertEquals(JobState.DONE, j.state)
        assertNull(j.errorCode)
        assertEquals(100f, j.progress)
        assertTrue(File(root(), "81/${ItemFolder.MARKER}").readText().contains("\"state\": \"complete\""))
        assertFalse(j.cancelRequested)
        assertFalse(q.isRunning)
    }

    @Test
    fun cancelBeforeTheDownloaderStopsTheRunAtOnce() = runTest {
        val env = FakeEnv()
        val gate = CompletableDeferred<Unit>()
        val q = queue(env)
        env.script = { _, _, _, _ -> gate.await(); DownloadResult.Done(1, 1) }
        q.enqueue(snap(65))
        // Cancel before the scheduler ran anything: the run stops in its preflight.
        q.cancel(65)
        advanceUntilIdle()
        assertEquals(JobState.CANCELLED, q.state(65))
        assertTrue(env.downloadCalls.isEmpty())
        assertFalse(q.isRunning)
    }

    @Test
    fun aDroppedConnectionIsRetriedOnceOnANewSession() = runTest {
        val env = FakeEnv()
        var calls = 0
        env.script = { id, dir, _, _ ->
            calls++
            if (calls == 1) {
                File(dir, "half.mp4").writeBytes(ByteArray(10))
                alive = false // Steam dropped the connection mid-download
                DownloadResult.Cancelled
            } else {
                FakeEnv.writeVideo(dir, id)
                DownloadResult.Done(3, 3_000)
            }
        }
        val q = queue(env)
        q.enqueue(snap(71))
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(71))
        assertEquals(2, env.sessions.size)
        assertEquals(1, q.state.value.job(71)!!.attempts) // one attempt, two sessions
        assertTrue(q.state.value.job(71)!!.log.any { it.contains("lost") })
    }

    @Test
    fun aSecondDropFailsRetryably() = runTest {
        val env = FakeEnv()
        env.script = { _, _, _, _ ->
            alive = false
            DownloadResult.Cancelled
        }
        val q = queue(env)
        q.enqueue(snap(72))
        advanceUntilIdle()
        val j = q.state.value.job(72)!!
        assertEquals(JobState.FAILED, j.state)
        assertEquals("dropped", j.errorCode)
        assertEquals(2, env.sessions.size)
        assertTrue(j.state.retryable)
    }

    @Test
    fun tokenRejectedMidJobPausesTheQueue() = runTest {
        val env = FakeEnv()
        env.script = { _, dir, _, _ ->
            File(dir, "half.mp4").writeBytes(ByteArray(10))
            alive = false
            env.rejectLogin = true // the reconnect's logon is refused
            DownloadResult.Cancelled
        }
        val q = queue(env)
        q.enqueue(snap(81))
        q.enqueue(snap(82))
        advanceUntilIdle()
        val j = q.state.value.job(81)!!
        assertEquals(JobState.NEEDS_LOGIN, j.state)
        assertEquals("token_rejected", j.errorCode)
        assertTrue(j.error!!.contains("rejected"))
        assertTrue(q.state.value.paused)
        assertEquals(81L, q.state.value.loginItem)
        assertEquals(JobState.QUEUED, q.state(82))
        assertEquals(listOf(81L), env.downloadCalls)
        // Signing in again resumes both.
        env.rejectLogin = false
        env.script = { id, dir, _, _ -> FakeEnv.writeVideo(dir, id); DownloadResult.Done(3, 3_000) }
        q.resume()
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(81))
        assertEquals(JobState.DONE, q.state(82))
    }

    @Test
    fun steamUnreachableWaitsWithoutSpendingAttemptsAndResumesWhenTheLinkIsUp() = runTest {
        val env = FakeEnv().apply { offline = true }
        val q = queue(env)
        q.enqueue(snap(85))
        q.enqueue(snap(86))
        advanceUntilIdle()
        val j = q.state.value.job(85)!!
        assertEquals(JobState.QUEUED, j.state) // waiting, not failed
        assertEquals(0, j.attempts)
        assertEquals(DownloadJobs.Reasons.WAITING, j.note)
        assertEquals(JobState.QUEUED, q.state(86))
        assertFalse(q.state.value.paused)
        assertTrue(q.summary.value.waiting)
        assertTrue(q.hasPendingWork) // the connection keeps trying
        // Nothing retries in a loop meanwhile.
        advanceUntilIdle()
        assertEquals(0, q.state.value.job(85)!!.attempts)
        env.offline = false
        q.onSteamReachable()
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(85))
        assertEquals(1, q.state.value.job(85)!!.attempts)
        assertEquals(JobState.DONE, q.state(86))
        assertFalse(q.summary.value.waiting)
    }

    @Test
    fun noNetworkBeforeTheStartNeverFailsTheJob() = runTest {
        // Airplane mode first, then Download.
        val env = FakeEnv()
        val q = queue(env)
        q.setNetwork(false)
        q.enqueue(snap(87))
        advanceUntilIdle()
        val j = q.state.value.job(87)!!
        assertEquals(JobState.QUEUED, j.state)
        assertEquals(0, j.attempts)
        assertTrue(env.sessions.isEmpty())
        assertTrue(q.summary.value.waiting)
        q.setNetwork(true)
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(87))
        assertEquals(1, q.state.value.job(87)!!.attempts)
    }

    @Test
    fun losingTheNetworkMidDownloadPutsTheJobBackToWait() = runTest {
        val env = FakeEnv()
        lateinit var q: DownloadQueue
        var first = true
        env.script = { id, dir, isCancelled, progress ->
            if (first) {
                first = false
                File(dir, "half.mp4").writeBytes(ByteArray(10))
                progress(0.4f)
                q.setNetwork(false) // airplane mode during the download
                while (!isCancelled()) delay(100)
                DownloadResult.Cancelled
            } else {
                FakeEnv.writeVideo(dir, id)
                DownloadResult.Done(3, 3_000)
            }
        }
        q = queue(env)
        q.enqueue(snap(88))
        q.enqueue(snap(89))
        advanceUntilIdle()
        val j = q.state.value.job(88)!!
        assertEquals(JobState.QUEUED, j.state)
        assertEquals(0, j.attempts) // refunded
        assertTrue(File(root(), "88/half.mp4").exists()) // files kept for the resume
        // It is first in line again, before 89.
        assertEquals(1, DownloadJobs.position(q.state.value, 88))
        assertEquals(listOf(88L), env.downloadCalls)
        q.setNetwork(true)
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(88))
        assertEquals(JobState.DONE, q.state(89))
        assertEquals(listOf(88L, 88L, 89L), env.downloadCalls)
    }

    @Test
    fun aDropWhileOfflineWaitsInsteadOfFailing() = runTest {
        val env = FakeEnv()
        lateinit var q: DownloadQueue
        var calls = 0
        env.script = { id, dir, _, _ ->
            calls++
            if (calls == 1) {
                q.setNetwork(false)
                alive = false
                DownloadResult.Cancelled
            } else {
                FakeEnv.writeVideo(dir, id)
                DownloadResult.Done(3, 3_000)
            }
        }
        q = queue(env)
        q.enqueue(snap(90))
        advanceUntilIdle()
        assertEquals(JobState.QUEUED, q.state(90))
        assertEquals(1, env.sessions.size) // no second session tried without a network
        q.setNetwork(true)
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(90))
    }

    @Test
    fun signOutStopsTheRunningJobAsNeedsLoginAndASignInResumes() = runTest {
        val env = FakeEnv()
        lateinit var q: DownloadQueue
        var first = true
        env.script = { id, dir, isCancelled, _ ->
            if (first) {
                first = false
                File(dir, "half.mp4").writeBytes(ByteArray(10))
                q.onSignedOut()
                env.login = false
                var waited = 0
                while (!isCancelled() && waited++ < 100) delay(1_000)
                DownloadResult.Cancelled
            } else {
                FakeEnv.writeVideo(dir, id)
                DownloadResult.Done(3, 3_000)
            }
        }
        q = queue(env)
        q.enqueue(snap(91))
        q.enqueue(snap(92))
        advanceUntilIdle()
        assertEquals(JobState.NEEDS_LOGIN, q.state(91))
        assertEquals("signed_out", q.state.value.job(91)!!.errorCode)
        assertEquals(JobState.QUEUED, q.state(92))
        assertTrue(q.state.value.paused)
        env.login = true
        q.resume()
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(91))
        assertEquals(JobState.DONE, q.state(92))
    }

    @Test
    fun preflightStorageAndSpace() = runTest {
        val env = FakeEnv().apply { storage = "All files access is off." }
        val q = queue(env)
        q.enqueue(snap(95))
        advanceUntilIdle()
        assertEquals("storage", q.state.value.job(95)!!.errorCode)
        env.storage = null
        env.free = 1_000_000
        q.retry(95)
        advanceUntilIdle()
        val j = q.state.value.job(95)!!
        assertEquals("no_space", j.errorCode)
        assertTrue(j.error!!.startsWith("Not enough free space"))
        assertTrue(env.sessions.isEmpty())
    }

    @Test
    fun oneAtATimeByDefault() = runTest {
        val env = FakeEnv()
        val gates = (1..3).associate { 100L + it to CompletableDeferred<Unit>() }
        env.script = { id, dir, _, _ ->
            gates.getValue(id).await()
            FakeEnv.writeVideo(dir, id)
            DownloadResult.Done(3, 3_000)
        }
        val q = queue(env)
        gates.keys.forEach { q.enqueue(snap(it)) }
        advanceUntilIdle()
        assertEquals(listOf(JobState.RUNNING, JobState.QUEUED, JobState.QUEUED), gates.keys.map { q.state(it) })
        val sum = q.summary.value
        assertEquals(101L, sum.running?.id)
        assertEquals(1, sum.position)
        assertEquals(3, sum.total)
        assertTrue(sum.working)
        // The summary follows the running job's progress (the notification shows it).
        assertEquals(q.state.value.job(101), sum.running)
        gates.values.forEach { it.complete(Unit) }
        advanceUntilIdle()
        assertTrue(gates.keys.all { q.state(it) == JobState.DONE })
        assertEquals(1, env.maxConcurrent)
        assertFalse(q.summary.value.working)
    }

    @Test
    fun twoAtATimeNeverShareALoginId() = runTest {
        val env = FakeEnv()
        val gates = (1..5).associate { 200L + it to CompletableDeferred<Unit>() }
        env.script = { id, dir, _, _ ->
            gates.getValue(id).await()
            FakeEnv.writeVideo(dir, id)
            DownloadResult.Done(3, 3_000)
        }
        val q = queue(env, concurrency = 2)
        gates.keys.forEach { q.enqueue(snap(it)) }
        advanceUntilIdle()
        assertEquals(2, q.state.value.jobs.count { it.state == JobState.RUNNING })
        assertEquals(setOf(0, 1), q.state.value.jobs.mapNotNull { it.slot }.toSet())
        // Finish them out of order; each freed slot takes the next job.
        for (id in listOf(202L, 201L, 204L, 203L, 205L)) {
            gates.getValue(id).complete(Unit)
            advanceUntilIdle()
            assertTrue(q.state.value.jobs.count { it.state == JobState.RUNNING } <= 2)
        }
        assertTrue(gates.keys.all { q.state(it) == JobState.DONE })
        assertEquals(2, env.maxConcurrent)
        assertFalse("two runs shared a login id", env.sharedLoginId)
        assertEquals(setOf(0x57450002, 0x57450003), env.sessions.map { it.loginId }.toSet())
    }

    @Test
    fun aKilledProcessResumesFromJobsJsonWhenTheAppOpens() = runTest {
        val env = FakeEnv()
        val never = CompletableDeferred<Unit>()
        env.script = { _, dir, _, progress ->
            File(dir, "half.mp4").writeBytes(ByteArray(10))
            progress(0.4f)
            never.await()
            DownloadResult.Done(1, 1)
        }
        val scope1 = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val q1 = queue(env, scope = scope1)
        q1.enqueue(snap(301))
        q1.enqueue(snap(302))
        q1.enqueue(snap(303))
        advanceUntilIdle()
        assertEquals(JobState.RUNNING, q1.state(301))
        // Android kills the process: the file still says "running".
        scope1.cancel()
        assertEquals(JobState.RUNNING, store().read()!!.job(301)!!.state)

        val env2 = FakeEnv()
        val q2 = queue(env2, open = false)
        val j = q2.state.value.job(301)!!
        assertEquals(JobState.QUEUED, j.state)
        assertEquals(DownloadJobs.Reasons.INTERRUPTED, j.note)
        assertEquals(1, j.attempts)
        assertEquals(301L, DownloadJobs.next(q2.state.value, 1, emptySet()))
        // Nothing runs until the app is opened.
        advanceUntilIdle()
        assertTrue(env2.downloadCalls.isEmpty())
        q2.setAppOpened()
        advanceUntilIdle()
        assertEquals(listOf(301L, 302L, 303L), env2.downloadCalls)
        assertEquals(JobState.DONE, q2.state(301))
        assertEquals(2, q2.state.value.job(301)!!.attempts)
    }

    @Test
    fun removeClearAndForget() = runTest {
        val env = FakeEnv()
        env.infos[402] = ItemInfo(ItemInfo.Status.NOT_FOUND, null, 0, null)
        val q = queue(env)
        q.enqueue(snap(401))
        q.enqueue(snap(402))
        advanceUntilIdle()
        assertTrue(q.remove(402))
        assertNull(q.state.value.job(402))
        q.clearFinished()
        assertTrue(q.state.value.jobs.isEmpty())
        q.enqueue(snap(403))
        q.forget(403) // queued: a delete must not drop an active job
        assertNotNull(q.state.value.job(403))
    }

    @Test
    fun suspendPutsTheRunningJobBackAtTheFront() = runTest {
        val env = FakeEnv()
        lateinit var q: DownloadQueue
        var first = true
        env.script = { id, dir, isCancelled, _ ->
            if (first) {
                first = false
                q.suspendAll() // Android's foreground-service time limit
                var waited = 0
                while (!isCancelled() && waited++ < 100) delay(1_000)
                DownloadResult.Cancelled
            } else {
                FakeEnv.writeVideo(dir, id)
                DownloadResult.Done(3, 3_000)
            }
        }
        q = queue(env)
        q.enqueue(snap(501))
        q.enqueue(snap(502))
        advanceUntilIdle()
        assertEquals(JobState.QUEUED, q.state(501))
        assertEquals(DownloadJobs.Reasons.SUSPENDED, q.state.value.job(501)!!.note)
        assertEquals(JobState.QUEUED, q.state(502))
        assertFalse(q.summary.value.working)
        q.setAppOpened()
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(501))
        assertEquals(JobState.DONE, q.state(502))
    }

    /** Review 1, B-L3: the wake lock is taken again for every job, not once for a batch that can outlast it. */
    @Test
    fun theWakeLockIsRenewedForEachJob() = runTest {
        val env = FakeEnv()
        val q = queue(env)
        q.enqueue(snap(601))
        q.enqueue(snap(602))
        q.enqueue(snap(603))
        advanceUntilIdle()
        assertTrue((601L..603L).all { q.state(it) == JobState.DONE })
        assertEquals(listOf(true, true, true, false), running)
    }

    /** Review 1, B-L7: "Add by ID" carries no size; Steam's size is checked against the free space before anything is written. */
    @Test
    fun theSpaceCheckUsesSteamsSizeOnceItIsKnown() = runTest {
        val env = FakeEnv().apply { free = 2_000_000_000 }
        env.infos[701] = ItemInfo(ItemInfo.Status.OK, "Huge", WorkshopPaths.WALLPAPER_ENGINE_APP_ID, 3_000_000_000)
        val q = queue(env)
        q.enqueue(JobSnapshot(701))
        advanceUntilIdle()
        val j = q.state.value.job(701)!!
        assertEquals("no_space", j.errorCode)
        assertEquals(3_000_000_000L, j.fileSize)
        assertTrue(env.downloadCalls.isEmpty())
        assertFalse("nothing written before the check", File(root(), "701/${ItemFolder.MARKER}").exists())
        // An edited favorite with an invented size: Steam's real size wins, and the download runs.
        env.infos[702] = ItemInfo(ItemInfo.Status.OK, "Small", WorkshopPaths.WALLPAPER_ENGINE_APP_ID, 5_000_000)
        q.enqueue(JobSnapshot(702, "Small", null, 1_000_000_000_000_000L, "Video"))
        advanceUntilIdle()
        assertEquals(JobState.DONE, q.state(702))
        assertEquals(5_000_000L, q.state.value.job(702)!!.fileSize)
    }

    /** Review 1, B-L8: Cancel while the job is already stopping for a lost network cancels it instead of re-queueing it. */
    @Test
    fun cancelDuringAnOfflineStopCancels() = runTest {
        val env = FakeEnv()
        lateinit var q: DownloadQueue
        env.script = { id, dir, isCancelled, _ ->
            File(dir, "half.mp4").writeBytes(ByteArray(10))
            q.setNetwork(false) // the network goes away...
            q.cancel(id) // ...and the user taps Cancel while the job winds down
            while (!isCancelled()) delay(100)
            DownloadResult.Cancelled
        }
        q = queue(env)
        q.enqueue(snap(801))
        advanceUntilIdle()
        assertEquals(JobState.CANCELLED, q.state(801))
        q.setNetwork(true)
        advanceUntilIdle()
        assertEquals(JobState.CANCELLED, q.state(801))
        assertEquals(listOf(801L), env.downloadCalls)
    }

    /** Review 1, B-L9: Android's time limit with jobs only waiting: the summary stops calling it work at once. */
    @Test
    fun suspendWithNothingRunningPublishesTheSummary() = runTest {
        val env = FakeEnv()
        val q = queue(env)
        q.setNetwork(false)
        q.enqueue(snap(811))
        advanceUntilIdle()
        assertTrue(q.summary.value.working)
        q.suspendAll()
        assertFalse(q.summary.value.working)
        // Opening the app makes it work again (the service is started for that change).
        q.setAppOpened()
        assertTrue(q.summary.value.working)
    }

    /** Review 1, B-L10: a save before load() must not replace jobs.json. */
    @Test
    fun nothingIsSavedBeforeTheFileWasRead() = runTest {
        val existing = QueueFile(jobs = listOf(io.github.berusella.wesearch.logic.Job(id = 821, title = "Saved", state = JobState.QUEUED)))
        store().write(existing)
        val q = DownloadQueue(
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            store = store(),
            env = FakeEnv(),
            root = ::root,
            clock = { now++ },
        )
        q.saveNow()
        q.suspendAll()
        advanceUntilIdle()
        assertEquals(listOf(821L), store().read()!!.jobs.map { it.id })
        q.load()
        advanceUntilIdle()
        assertEquals(listOf(821L), store().read()!!.jobs.map { it.id })
    }
}
