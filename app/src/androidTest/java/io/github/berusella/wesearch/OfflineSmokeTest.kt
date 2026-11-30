package io.github.berusella.wesearch

import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.logic.GlobalBanner
import io.github.berusella.wesearch.logic.Reach
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.browse.BROWSE_TILE_TAG
import io.github.berusella.wesearch.ui.browse.BrowseViewModel
import io.github.berusella.wesearch.ui.components.appBannerTag
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Offline and back, on the emulator: Browse loads live tiles; then Wi-Fi and mobile data are
 * switched off with `svc` (adb shell rights, which the instrumentation has). The app must notice
 * through its ConnectivityManager callback, show the one-line offline banner and keep the tiles;
 * a Retry while offline keeps them too. Then the network comes back: the banner goes, Steam is
 * up again, without restarting anything. If `svc` has no effect on this emulator image, the
 * test says so and drives the same path through the app's network hook (AppGraph.setNetwork).
 */
@RunWith(AndroidJUnit4::class)
class OfflineSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun say(msg: String) = Log.i("WeSmoke", msg)

    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    private fun shell(cmd: String) {
        ui.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        }
    }

    private fun networkOn() {
        shell("svc wifi enable")
        shell("svc data enable")
    }

    @Test
    fun offlineBannerKeepsTilesAndRecovers() {
        val graph = WeApp.graph(compose.activity)
        val shown = try {
            compose.waitUntil(timeoutMillis = 90_000) { compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().isNotEmpty() }
            true
        } catch (e: Throwable) {
            false
        }
        if (!shown) {
            say("offline: NO NETWORK PATH TO STEAM; skipping")
            assumeTrue(false)
        }
        val browse = compose.runOnUiThread { ViewModelProvider(compose.activity)[BrowseViewModel::class.java] }
        val tiles = browse.results.value.items.size
        browse.saveNow() // results-cache.json, as when the app goes to the background
        var usedHook = false
        try {
            shell("svc wifi disable")
            shell("svc data disable")
            val t0 = System.currentTimeMillis()
            val noticed = try {
                compose.waitUntil(timeoutMillis = 20_000) { graph.net.value.reach == Reach.NO_NETWORK }
                true
            } catch (e: Throwable) {
                false
            }
            if (noticed) {
                say("offline: svc switched the network off; the app noticed after ${System.currentTimeMillis() - t0} ms")
            } else {
                usedHook = true
                say("offline: svc had no visible effect on this emulator (reach ${graph.net.value.reach}); using the app's network hook")
                compose.runOnUiThread { graph.setNetwork(false, immediate = true) }
                compose.waitUntil(timeoutMillis = 5_000) { graph.net.value.reach == Reach.NO_NETWORK }
            }
            compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(appBannerTag(GlobalBanner.OFFLINE)).fetchSemanticsNodes().isNotEmpty() }
            // Retry while offline: the saved tiles stay, no error screen.
            compose.runOnUiThread { browse.retry() }
            Thread.sleep(8_000)
            val left = compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().size
            say("offline: banner shown; ${browse.results.value.items.size} of $tiles items still listed ($left tiles composed); error \"${browse.results.value.error}\"")
            if (left == 0 || browse.results.value.items.isEmpty()) throw AssertionError("the tiles went away offline")
            ui.executeShellCommand("screencap -p /data/local/tmp/emu-offline.png").close()
            Thread.sleep(1_500)
        } finally {
            networkOn()
            if (usedHook) compose.runOnUiThread { graph.setNetwork(true) }
        }
        val t1 = System.currentTimeMillis()
        compose.waitUntil(timeoutMillis = 90_000) { graph.net.value.reach == Reach.ONLINE && graph.connection.link.value is LinkState.Up }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(appBannerTag(GlobalBanner.OFFLINE)).fetchSemanticsNodes().isEmpty() }
        say("offline: back online after ${System.currentTimeMillis() - t1} ms; link ${graph.connection.link.value}; banner gone; ${browse.results.value.items.size} items")
        Thread.sleep(3_000)
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-online-again.png").close()
        Thread.sleep(1_500)
    }
}
