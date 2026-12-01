package io.github.berusella.wesearch.work

import io.github.berusella.wesearch.convert.ConversionsState
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.convert.ConvertRunning
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.download.QueueSummary
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import weworkshop.mpkg.ConvertProgress
import weworkshop.mpkg.Quality
import java.io.File

/** Background work driven through its interface, with a fake keep-alive and fake workers. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BackgroundWorkTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Records what the module asks of Android; a second release of one wake lock is a bug. */
    private class FakeKeepAlive : KeepAlive {
        val events = mutableListOf<String>()
        private var next = 0
        private val held = LinkedHashMap<Int, String>()
        val acquired = mutableListOf<Pair<String, Long>>()
        val doubleReleases = mutableListOf<String>()

        val heldTags: List<String> get() = held.values.toList()

        override fun start() {
            events += "start"
        }

        override fun show(status: ForegroundStatus) {
            events += "show ${status.text}"
        }

        override fun stop() {
            events += "stop"
        }

        override fun wakeLock(tag: String, timeoutMs: Long): () -> Unit {
            val id = ++next
            held[id] = tag
            acquired += tag to timeoutMs
            return { if (held.remove(id) == null) doubleReleases += tag }
        }
    }

    private class FakeWorkers : Workers {
        override val signIn = MutableStateFlow<SessionState>(SessionState.SignedIn(1))
        override val downloads = MutableStateFlow(IDLE)
        override val conversions = MutableStateFlow(ConversionsState())
        val calls = mutableListOf<String>()
        val converted = mutableListOf<ConvertRequest>()

        override fun cancelSignIn() {
            calls += "cancelSignIn"
        }

        override fun cancelDownloads() {
            calls += "cancelDownloads"
        }

        override fun suspendDownloads() {
            calls += "suspendDownloads"
        }

        override fun cancelConversions() {
            calls += "cancelConversions"
        }

        override fun convert(req: ConvertRequest) {
            converted += req
        }
    }

    private val android = FakeKeepAlive()
    private val workers = FakeWorkers()
    private var settings = AppSettings()
    private val log = mutableListOf<String>()

    private fun TestScope.work(): BackgroundWork =
        BackgroundWork(backgroundScope, android, workers, { settings }, { tmp.root }, log = { log += it }).also { runCurrent() }

    private fun downloading(text: String = "Rain", pct: Float = 10f) = QueueSummary(
        Job(id = 7, title = text, state = JobState.RUNNING, phase = Phase.DOWNLOADING, progress = pct), 1, 1, working = true, paused = false,
    )

    private fun converting(id: Long, title: String) =
        ConversionsState(running = ConvertRunning(ConvertRequest(id, title, Quality.AUTO), ConvertProgress(ConvertProgress.Step.READING)))

    // ---- keep-alive for each kind of work --------------------------------------------------

    @Test
    fun downloadsStartTheServiceUpdateItAndStopItAfterTheGap() = runTest {
        val w = work()
        assertNull(w.status.value)
        assertEquals(emptyList<String>(), android.events)
        workers.downloads.value = downloading(pct = 10f)
        runCurrent()
        workers.downloads.value = downloading(pct = 50f)
        runCurrent()
        assertEquals(listOf("start", "show Rain · 50%"), android.events)
        workers.downloads.value = IDLE
        advanceTimeBy(BackgroundWork.GAP_MS - 1)
        assertEquals("not before the gap has passed", listOf("start", "show Rain · 50%"), android.events)
        advanceTimeBy(2)
        assertEquals(listOf("start", "show Rain · 50%", "stop"), android.events)
        assertNull(w.status.value)
    }

    @Test
    fun aSignInStartsTheServiceAtOnceAndHoldsAWakeLockUntilItEnds() = runTest {
        val w = work()
        val ended = w.signInBegun()
        // Started on the tap itself, before the status flow has seen anything.
        assertEquals(listOf("start"), android.events)
        assertEquals(listOf(BackgroundWork.SIGN_IN_TAG to BackgroundWork.SIGN_IN_WAKE_MS), android.acquired)
        workers.signIn.value = SessionState.AwaitingApproval(CodeKind.DEVICE)
        runCurrent()
        assertEquals(ForegroundStatus.Kind.SIGN_IN, w.status.value?.kind)
        workers.signIn.value = SessionState.SignedIn(1)
        ended()
        ended() // a second call does nothing
        assertEquals(emptyList<String>(), android.heldTags)
        assertEquals(emptyList<String>(), android.doubleReleases)
        advanceTimeBy(BackgroundWork.GAP_MS + 1)
        assertEquals("stop", android.events.last())
    }

    @Test
    fun aSignInThatDoesNotWaitForTheUserNeedsNoService() = runTest {
        val w = work()
        workers.signIn.value = SessionState.Working("Signing in", interactive = false)
        runCurrent()
        assertNull(w.status.value)
        assertEquals(emptyList<String>(), android.events)
    }

    @Test
    fun conversionsKeepTheServiceAndAWakeLockWhileTheyRun() = runTest {
        val w = work()
        workers.conversions.value = ConversionsState(queued = listOf(ConvertRequest(5, "Rain", Quality.AUTO, auto = true)))
        w.conversionRunning(true)
        runCurrent()
        assertEquals(listOf("start"), android.events)
        assertEquals(listOf(BackgroundWork.CONVERT_TAG), android.heldTags)
        assertEquals(BackgroundWork.CONVERT_WAKE_MS, android.acquired.single().second)
        workers.conversions.value = ConversionsState()
        w.conversionRunning(false)
        advanceTimeBy(BackgroundWork.GAP_MS + 1)
        assertEquals(listOf("start", "stop"), android.events)
        assertEquals(emptyList<String>(), android.heldTags)
    }

    @Test
    fun downloadsComeFirstThenTheSignInThenConversionsWithoutAStopBetween() = runTest {
        val w = work()
        workers.conversions.value = converting(5, "Snow")
        workers.signIn.value = SessionState.AwaitingCode(CodeKind.EMAIL, null, false)
        workers.downloads.value = downloading()
        runCurrent()
        assertEquals(ForegroundStatus.Kind.DOWNLOADS, w.status.value?.kind)
        workers.downloads.value = IDLE
        runCurrent()
        assertEquals(ForegroundStatus.Kind.SIGN_IN, w.status.value?.kind)
        workers.signIn.value = SessionState.SignedIn(1)
        runCurrent()
        assertEquals(ForegroundStatus.Kind.CONVERSION, w.status.value?.kind)
        workers.conversions.value = ConversionsState()
        advanceTimeBy(BackgroundWork.GAP_MS + 1)
        assertEquals(1, android.events.count { it == "start" })
        assertEquals(1, android.events.count { it == "stop" })
        assertEquals("stop", android.events.last())
    }

    // ---- gaps --------------------------------------------------------------------------------

    /** Review 1, B-M2: the last download and its automatic conversion share one service. */
    @Test
    fun aShortGapBetweenADownloadAndItsConversionKeepsTheService() = runTest {
        val w = work()
        workers.downloads.value = downloading()
        runCurrent()
        workers.downloads.value = IDLE
        advanceTimeBy(1_000)
        workers.conversions.value = converting(7, "Rain")
        advanceTimeBy(10_000)
        assertEquals(listOf("start", "show Rain · reading the scene"), android.events)
        assertEquals(ForegroundStatus.Kind.CONVERSION, w.status.value?.kind)
    }

    @Test
    fun aLongGapStopsTheServiceAndTheNextWorkStartsItAgain() = runTest {
        val w = work()
        workers.downloads.value = downloading()
        runCurrent()
        workers.downloads.value = IDLE
        advanceTimeBy(BackgroundWork.GAP_MS + 1)
        workers.conversions.value = converting(7, "Rain")
        runCurrent()
        assertEquals(listOf("start", "stop", "start"), android.events)
        assertEquals(BackgroundWork.ServiceStart(w.status.value!!, stopNow = false), w.serviceStarted())
    }

    /**
     * The crash "did not call startForeground": two quick conversions. Whether the second comes
     * within the gap or after it, every start is answered with something to show, and a start
     * that comes after the work ended shows "Finishing" and stops at once (A-6).
     */
    @Test
    fun twoQuickConversions() = runTest {
        val w = work()
        workers.conversions.value = converting(1, "One")
        runCurrent()
        assertFalse(w.serviceStarted().stopNow)
        workers.conversions.value = ConversionsState()
        advanceTimeBy(100)
        workers.conversions.value = converting(2, "Two")
        advanceTimeBy(BackgroundWork.GAP_MS + 1)
        assertEquals("one service for both", 1, android.events.count { it == "start" })
        assertEquals(0, android.events.count { it == "stop" })

        workers.conversions.value = ConversionsState()
        advanceTimeBy(BackgroundWork.GAP_MS + 1)
        assertEquals("stop", android.events.last())
        // A start request still on its way when the work ended: it must still enter the foreground, then stop.
        assertEquals(BackgroundWork.ServiceStart(BackgroundWork.FINISHING, stopNow = true), w.serviceStarted())

        workers.conversions.value = converting(3, "Three")
        runCurrent()
        assertEquals("start", android.events.last())
        assertEquals(BackgroundWork.ServiceStart(w.status.value!!, stopNow = false), w.serviceStarted())
    }

    // ---- wake locks --------------------------------------------------------------------------

    /** Review 1, B-L3: each job takes the lock again with a fresh time limit; none leaks, none is released twice. */
    @Test
    fun wakeLocksAreBalanced() = runTest {
        val w = work()
        w.downloadsRunning(true)
        w.downloadsRunning(true) // the next job
        assertEquals(listOf(BackgroundWork.DOWNLOAD_TAG), android.heldTags)
        assertEquals(listOf(BackgroundWork.DOWNLOAD_TAG to BackgroundWork.DOWNLOAD_WAKE_MS, BackgroundWork.DOWNLOAD_TAG to BackgroundWork.DOWNLOAD_WAKE_MS), android.acquired)
        w.conversionRunning(true)
        val signIn = w.signInBegun()
        assertEquals(setOf(BackgroundWork.DOWNLOAD_TAG, BackgroundWork.CONVERT_TAG, BackgroundWork.SIGN_IN_TAG), android.heldTags.toSet())
        w.downloadsRunning(false)
        w.downloadsRunning(false)
        w.conversionRunning(false)
        w.conversionRunning(false)
        signIn()
        signIn()
        assertEquals(emptyList<String>(), android.heldTags)
        assertEquals(emptyList<String>(), android.doubleReleases)
        // Two sign-ins one after the other each hold their own lock.
        val a = w.signInBegun()
        a()
        val b = w.signInBegun()
        a()
        assertEquals(listOf(BackgroundWork.SIGN_IN_TAG), android.heldTags)
        b()
        assertEquals(emptyList<String>(), android.heldTags)
        assertEquals(emptyList<String>(), android.doubleReleases)
    }

    // ---- the notification's Cancel ----------------------------------------------------------

    /** Review 1, A-1: Cancel stops only what the notification is about. */
    @Test
    fun cancelStopsOnlyWhatTheNotificationShows() = runTest {
        val w = work()
        w.cancel(ForegroundStatus.Kind.SIGN_IN)
        w.cancel(ForegroundStatus.Kind.DOWNLOADS)
        w.cancel(ForegroundStatus.Kind.CONVERSION)
        assertEquals(listOf("cancelSignIn", "cancelDownloads", "cancelConversions"), workers.calls)

        // Kind unknown: what the notification shows now; downloads win over the sign-in and the conversion.
        workers.calls.clear()
        workers.signIn.value = SessionState.AwaitingApproval(CodeKind.DEVICE)
        workers.conversions.value = converting(5, "Snow")
        workers.downloads.value = downloading()
        runCurrent()
        w.cancel(null)
        assertEquals(listOf("cancelDownloads"), workers.calls)

        workers.calls.clear()
        workers.downloads.value = IDLE
        runCurrent()
        w.cancel(null)
        assertEquals(listOf("cancelSignIn"), workers.calls)
    }

    @Test
    fun cancelWithNothingShownDoesNothing() = runTest {
        val w = work()
        w.cancel(null)
        assertEquals(emptyList<String>(), workers.calls)
        assertTrue(log.single().contains("nothing to cancel"))
    }

    // ---- Android's time limit ---------------------------------------------------------------

    /** Downloads are suspended (they resume when the app opens); the sign-in and conversions stop too. */
    @Test
    fun theTimeLimitStopsEveryKindOfWork() = runTest {
        val w = work()
        workers.downloads.value = downloading()
        workers.conversions.value = converting(5, "Snow")
        runCurrent()
        w.timeLimitReached()
        assertEquals(listOf("suspendDownloads", "cancelSignIn", "cancelConversions"), workers.calls)
    }

    // ---- the app -----------------------------------------------------------------------------

    /** A-5: a start Android refused in the background is tried again when the app is opened. */
    @Test
    fun theAppStartingRestartsTheServiceOnlyWhileThereIsWork() = runTest {
        val w = work()
        w.appStarted()
        assertEquals(emptyList<String>(), android.events)
        workers.downloads.value = downloading()
        runCurrent()
        w.appStarted()
        assertEquals(listOf("start", "start"), android.events)
    }

    // ---- download -> conversion hand-off ---------------------------------------------------

    private fun itemFolder(id: Long, type: String, title: String = "Project title"): File =
        File(tmp.root, "$id").apply {
            mkdirs()
            File(this, "project.json").writeText("""{"title": "$title", "type": "$type", "file": "scene.json"}""")
            File(this, "scene.pkg").writeBytes(ByteArray(16))
        }

    @Test
    fun aFinishedSceneIsHandedToTheConverter() = runTest {
        val w = work()
        itemFolder(11, "scene")
        w.downloadFinished(Job(id = 11, title = "Job title", state = JobState.DONE))
        assertEquals(listOf(ConvertRequest(11, "Job title", settings.quality, auto = true)), workers.converted)
        // No title on the job: the folder's.
        workers.converted.clear()
        w.downloadFinished(Job(id = 11, title = "", state = JobState.DONE))
        assertEquals("Project title", workers.converted.single().title)
    }

    @Test
    fun onlyAFinishedSceneWithTheSettingOnIsConverted() = runTest {
        val w = work()
        itemFolder(11, "scene")
        itemFolder(12, "video")
        w.downloadFinished(Job(id = 11, title = "t", state = JobState.FAILED))
        w.downloadFinished(Job(id = 11, title = "t", state = JobState.CANCELLED))
        w.downloadFinished(Job(id = 12, title = "t", state = JobState.DONE))
        w.downloadFinished(Job(id = 13, title = "t", state = JobState.DONE)) // no folder
        settings = AppSettings(convertAfterDownload = false)
        w.downloadFinished(Job(id = 11, title = "t", state = JobState.DONE))
        assertEquals(emptyList<ConvertRequest>(), workers.converted)
    }

    @Test
    fun theHandOffUsesTheChosenQuality() = runTest {
        val w = work()
        itemFolder(11, "scene")
        settings = AppSettings(convertQuality = Quality.HALF.wire)
        w.downloadFinished(Job(id = 11, title = "t", state = JobState.DONE))
        assertEquals(Quality.HALF, workers.converted.single().quality)
    }

    private companion object {
        val IDLE = QueueSummary(null, 0, 0, working = false, paused = false)
    }
}
