package io.github.berusella.wesearch

import io.github.berusella.wesearch.download.DownloadEvent
import io.github.berusella.wesearch.download.DownloadState
import io.github.berusella.wesearch.download.reduce
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.ForegroundStatus
import io.github.berusella.wesearch.steam.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateTest {
    private val started = DownloadState.Idle.reduce(DownloadEvent.Started(5, "/d/5"))

    @Test
    fun startEntersRunning() {
        assertEquals(DownloadState.Running(5, "/d/5", "Starting", null), started)
    }

    @Test
    fun progressOnlyMovesForwardAndIsClamped() {
        var s = started.reduce(DownloadEvent.Progress(0.5f))
        s = s.reduce(DownloadEvent.Progress(0.3f))
        assertEquals(0.5f, (s as DownloadState.Running).fraction)
        s = s.reduce(DownloadEvent.Progress(7f))
        assertEquals(1f, (s as DownloadState.Running).fraction)
    }

    @Test
    fun finishedMapsToDoneFailedOrCancelled() {
        assertEquals(DownloadState.Done(5, "/d/5", 3, 100), started.reduce(DownloadEvent.Finished(true, 3, 100, null, false)))
        assertEquals(DownloadState.Failed(5, "/d/5", "boom"), started.reduce(DownloadEvent.Finished(false, 0, 0, "boom", false)))
        assertEquals(DownloadState.Failed(5, "/d/5", "Cancelled"), started.reduce(DownloadEvent.Finished(true, 3, 100, null, true)))
    }

    @Test
    fun eventsOutsideRunningAreIgnored() {
        assertEquals(DownloadState.Idle, DownloadState.Idle.reduce(DownloadEvent.Progress(0.4f)))
        assertEquals(DownloadState.Idle, DownloadState.Idle.reduce(DownloadEvent.Finished(true, 1, 1, null, false)))
        val done = DownloadState.Done(1, "/d", 1, 1)
        assertEquals(done, done.reduce(DownloadEvent.Stage("x")))
    }

    @Test
    fun cancelRequestMarksRunning() {
        val s = started.reduce(DownloadEvent.CancelRequested) as DownloadState.Running
        assertTrue(s.cancelling)
        assertEquals("Cancelling", s.stage)
    }

    @Test
    fun foregroundStatusOnlyForInteractiveWork() {
        assertNull(ForegroundStatus.from(SessionState.SignedIn(3), DownloadState.Idle))
        assertNull(ForegroundStatus.from(SessionState.Working("Connecting", interactive = false), DownloadState.Idle))
        assertEquals("Signing in to Steam", ForegroundStatus.from(SessionState.AwaitingApproval(CodeKind.DEVICE), DownloadState.Idle)?.title)
        assertEquals(
            "Enter the Steam Guard code",
            ForegroundStatus.from(SessionState.AwaitingCode(CodeKind.EMAIL, null, false), DownloadState.Idle)?.text,
        )
        val running = DownloadState.Running(7, "/d/7", "Downloading", 0.25f)
        assertEquals(ForegroundStatus("Downloading 7", "Downloading 25%", 0.25f), ForegroundStatus.from(SessionState.SignedIn(1), running))
    }
}
