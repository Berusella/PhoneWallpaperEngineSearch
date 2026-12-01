package io.github.berusella.wesearch

import io.github.berusella.wesearch.download.QueueSummary
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.ForegroundStatus
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.steam.bridgeNullGaps
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundStatusTest {
    private val idle = QueueSummary(null, 0, 0, working = false, paused = false)

    @Test
    fun onlyInteractiveSignInWithoutDownloads() {
        assertNull(ForegroundStatus.from(SessionState.SignedIn(3), idle))
        assertNull(ForegroundStatus.from(SessionState.Working("Connecting", interactive = false), idle))
        assertEquals("Signing in to Steam", ForegroundStatus.from(SessionState.AwaitingApproval(CodeKind.DEVICE), idle)?.title)
        assertEquals("Enter the Steam Guard code", ForegroundStatus.from(SessionState.AwaitingCode(CodeKind.EMAIL, null, false), idle)?.text)
    }

    @Test
    fun downloadsAggregateTheQueue() {
        val j = Job(id = 7, title = "Rain", state = JobState.RUNNING, phase = Phase.DOWNLOADING, progress = 45.5f)
        val s = ForegroundStatus.from(SessionState.SignedIn(1), QueueSummary(j, 2, 5, working = true, paused = false))!!
        assertEquals(ForegroundStatus("Downloading 2 of 5", "Rain · 45%", 0.45f, downloads = true), s)
        val one = ForegroundStatus.from(SessionState.SignedIn(1), QueueSummary(j.copy(progress = null, phase = Phase.CONNECTING, title = ""), 1, 1, true, false))!!
        assertEquals(ForegroundStatus("Downloading", "Item 7 · Connecting to Steam…", null, downloads = true), one)
        // Between two jobs.
        assertEquals("Starting the next download", ForegroundStatus.from(SessionState.SignedIn(1), QueueSummary(null, 2, 3, true, false))!!.text)
    }

    /** Review 1, A-1: the notification's Cancel stops only what it shows. */
    @Test
    fun eachStatusSaysWhatItIsAbout() {
        val dl = ForegroundStatus.from(SessionState.AwaitingApproval(CodeKind.DEVICE), QueueSummary(null, 1, 2, true, false))!!
        assertEquals(ForegroundStatus.Kind.DOWNLOADS, dl.kind)
        // A paused queue (needs sign-in) is not "working": the sign-in shows, and its Cancel is the sign-in's.
        val signIn = ForegroundStatus.from(SessionState.AwaitingApproval(CodeKind.DEVICE), QueueSummary(null, 1, 4, working = false, paused = true))!!
        assertEquals(ForegroundStatus.Kind.SIGN_IN, signIn.kind)
        val conv = ForegroundStatus.converting(
            io.github.berusella.wesearch.convert.ConversionsState(queued = listOf(io.github.berusella.wesearch.convert.ConvertRequest(5, "Rain", weworkshop.mpkg.Quality.AUTO, auto = true))),
        )!!
        assertEquals(ForegroundStatus.Kind.CONVERSION, conv.kind)
    }

    /** Review 1, B-M2 / A-5: a short null between two pieces of work does not reach the service. */
    @Test
    fun shortGapsAreBridged() = kotlinx.coroutines.test.runTest {
        val a = ForegroundStatus("Downloading", "a", null, downloads = true)
        val b = ForegroundStatus("Converting for the phone", "b", null, conversion = true)
        val src = kotlinx.coroutines.flow.MutableStateFlow<ForegroundStatus?>(a)
        val seen = mutableListOf<ForegroundStatus?>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            src.bridgeNullGaps(3_000).collect { seen += it }
        }
        src.value = null
        advanceTimeBy(1_000)
        src.value = b
        advanceTimeBy(10_000)
        assertEquals(listOf(a, b), seen)
        src.value = null
        advanceTimeBy(3_001)
        assertEquals(listOf(a, b, null), seen)
    }
}
