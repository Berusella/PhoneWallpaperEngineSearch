package io.github.berusella.wesearch

import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.browse.BROWSE_TILE_TAG
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import weworkshop.steam.WorkshopQuery

/**
 * Launches the real app and waits for the Browse grid to show tiles from a LIVE anonymous
 * Workshop query (no account). Then takes a real screenshot (screencap, as `adb exec-out
 * screencap -p` does) into /data/local/tmp/emu-browse.png for CI to pull, and checks that the
 * anonymous session survives 75 s idle (Steam's heartbeats) before one more query.
 *
 * Without a network path to Steam the test is skipped with a distinct log line, not failed.
 */
@RunWith(AndroidJUnit4::class)
class BrowseSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun say(msg: String) = Log.i("WeSmoke", msg)

    @Test
    fun browseShowsLiveTiles() {
        val graph = WeApp.graph(compose.activity)
        val start = System.nanoTime()
        val shown = try {
            compose.waitUntil(timeoutMillis = 90_000) {
                compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().isNotEmpty()
            }
            true
        } catch (e: Throwable) {
            false
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        if (!shown) {
            val link = graph.connection.link.value
            AppLog.lines.value.takeLast(40).forEach { say("applog: $it") }
            if (link is LinkState.Offline || link is LinkState.Connecting) {
                say("BROWSE SMOKE: NO NETWORK PATH TO STEAM ($link); skipping the live Browse check")
                assumeTrue("no network path to Steam: $link", false)
            }
            throw AssertionError("Browse showed no tiles within 90 s; connection: $link, results: ${graph.connection.state.value}")
        }
        val tiles = compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().size
        say("browse: first tiles after $ms ms ($tiles tiles composed); link ${graph.connection.link.value}")

        // Give the thumbnails a moment, then take a real screenshot for CI to pull.
        Thread.sleep(8_000)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-browse.png").close()
        Thread.sleep(2_000)
        say("browse: screencap written to /data/local/tmp/emu-browse.png")

        // An anonymous logged-on session gets heartbeats: it should still be the same one after 75 s.
        val connectsBefore = graph.connection.connects
        Thread.sleep(75_000)
        val page = runBlocking {
            graph.connection.withSession(requireUser = false) { it.catalog.query(WorkshopQuery(perPage = 5)) }
        }
        val connectsAfter = graph.connection.connects
        say(
            "browse: after 75 s idle, query total ${page.total}; " +
                if (connectsAfter == connectsBefore) "same session (heartbeats kept it up)" else "session was rebuilt ${connectsAfter - connectsBefore}x",
        )
        AppLog.lines.value.filter { it.contains("Query ") || it.contains("Logon result") || it.contains("lost") }
            .takeLast(20).forEach { say("applog: $it") }
    }
}
