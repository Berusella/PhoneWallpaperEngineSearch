package io.github.berusella.wesearch

import io.github.berusella.wesearch.download.QueueSummary
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.ForegroundStatus
import io.github.berusella.wesearch.steam.SessionState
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
}
