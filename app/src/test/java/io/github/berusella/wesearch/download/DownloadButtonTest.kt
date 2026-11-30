package io.github.berusella.wesearch.download

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadButtonTest {
    private val id = 2717470446L
    private val other = 1234L

    @Test
    fun idleGoesThroughSignInThenStorage() {
        assertEquals(DlButton.NeedsSignIn, DlButtons.model(id, DownloadState.Idle, hasLogin = false, storageGranted = false))
        assertEquals(DlButton.NeedsSignIn, DlButtons.model(id, DownloadState.Idle, hasLogin = false, storageGranted = true))
        assertEquals(DlButton.NeedsStorage, DlButtons.model(id, DownloadState.Idle, hasLogin = true, storageGranted = false))
        assertEquals(DlButton.Ready(), DlButtons.model(id, DownloadState.Idle, hasLogin = true, storageGranted = true))
    }

    @Test
    fun thisItemsDownloadWinsOverTheChecks() {
        val running = DownloadState.Running(id, "/d/$id", "Downloading", 0.456f)
        assertEquals(DlButton.Running("Downloading", 45, false), DlButtons.model(id, running, hasLogin = false, storageGranted = false))
        val starting = DownloadState.Running(id, "/d/$id", "Connecting to Steam", null)
        assertEquals(DlButton.Running("Connecting to Steam", null, false), DlButtons.model(id, starting, true, true))
        val done = DownloadState.Done(id, "/d/$id", 14, 10_534_712)
        assertEquals(DlButton.Done("/d/$id", 10_534_712, 14), DlButtons.model(id, done, true, true))
        val failed = DownloadState.Failed(id, "/d/$id", "Steam reports item $id as FileNotFound")
        assertEquals(DlButton.Failed("Steam reports item $id as FileNotFound", cancelled = false), DlButtons.model(id, failed, true, true))
        val cancelled = DownloadState.Failed(id, "/d/$id", DlButtons.CANCELLED)
        assertEquals(DlButton.Failed(DlButtons.CANCELLED, cancelled = true), DlButtons.model(id, cancelled, true, true))
    }

    @Test
    fun anotherItemsDownloadBlocksButDoesNotShow() {
        val running = DownloadState.Running(other, "/d/$other", "Downloading", 0.5f)
        assertEquals(DlButton.Ready(blockedBy = other), DlButtons.model(id, running, true, true))
        assertEquals(DlButton.Ready(), DlButtons.model(id, DownloadState.Done(other, "/d", 1, 1), true, true))
        assertEquals(DlButton.NeedsSignIn, DlButtons.model(id, DownloadState.Failed(other, "/d", "x"), false, true))
    }

    @Test
    fun aTapChecksInTheSameOrderAndAllowsOneAtATime() {
        assertEquals(StartResult.NEEDS_SIGN_IN, DlButtons.startCheck(hasLogin = false, storageGranted = false, running = true))
        assertEquals(StartResult.NEEDS_STORAGE, DlButtons.startCheck(hasLogin = true, storageGranted = false, running = true))
        assertEquals(StartResult.BUSY, DlButtons.startCheck(hasLogin = true, storageGranted = true, running = true))
        assertEquals(StartResult.STARTED, DlButtons.startCheck(hasLogin = true, storageGranted = true, running = false))
    }

    @Test
    fun runningLabels() {
        assertEquals("Downloading 45%", DlButtons.runningLabel(DlButton.Running("Downloading", 45, false)))
        assertEquals("Connecting to Steam…", DlButtons.runningLabel(DlButton.Running("Connecting to Steam", null, false)))
        assertEquals("Cancelling…", DlButtons.runningLabel(DlButton.Running("Cancelling", 45, true)))
    }

    @Test
    fun theReducerFeedsTheButton() {
        // The same events SingleDownload sends, start to finish.
        var s: DownloadState = DownloadState.Idle
        s = s.reduce(DownloadEvent.Started(id, "/d/$id"))
        assertEquals(DlButton.Running("Starting", null, false), DlButtons.model(id, s, true, true))
        s = s.reduce(DownloadEvent.Progress(0.999f))
        assertEquals(99, (DlButtons.model(id, s, true, true) as DlButton.Running).percent)
        s = s.reduce(DownloadEvent.CancelRequested)
        assertEquals(true, (DlButtons.model(id, s, true, true) as DlButton.Running).cancelling)
        s = s.reduce(DownloadEvent.Finished(false, 0, 0, null, cancelled = true))
        assertEquals(DlButton.Failed(DlButtons.CANCELLED, cancelled = true), DlButtons.model(id, s, true, true))
    }
}
