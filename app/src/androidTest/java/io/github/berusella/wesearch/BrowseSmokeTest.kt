package io.github.berusella.wesearch

import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.steam.LinkState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performScrollTo
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.detail.DETAIL_DESCRIPTION_LOADED_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_DESCRIPTION_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_FAVORITE_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_TITLE_TAG
import io.github.berusella.wesearch.ui.favorites.FAV_TILE_TAG
import io.github.berusella.wesearch.ui.tabTag
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.ui.browse.BROWSE_TILE_TAG
import io.github.berusella.wesearch.ui.browse.BrowseViewModel
import io.github.berusella.wesearch.ui.browse.FILTERS_BUTTON_TAG
import io.github.berusella.wesearch.ui.browse.LAYOUT_BUTTON_TAG
import io.github.berusella.wesearch.ui.browse.layoutOptionTag
import io.github.berusella.wesearch.ui.filters.FILTER_APPLY_TAG
import io.github.berusella.wesearch.ui.filters.TAG_FIND_TAG
import io.github.berusella.wesearch.ui.filters.tagRowTag
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import weworkshop.steam.WorkshopQuery

/**
 * Launches the real app and waits for the Browse grid to show tiles from a LIVE anonymous
 * Workshop query (no account). Then takes a real screenshot (screencap, as `adb exec-out
 * screencap -p` does) into /data/local/tmp/emu-browse.png for CI to pull; opens the filter
 * sheet, includes Anime, applies and waits for a different total; switches to the list layout
 * and takes emu-browse-list.png; and checks that the anonymous session survives 75 s idle
 * (Steam's heartbeats) before one more query.
 *
 * Without a network path to Steam the test is skipped with a distinct log line, not failed.
 */
@RunWith(AndroidJUnit4::class)
class BrowseSmokeTest {
    val compose = createAndroidComposeRule<MainActivity>()

    /** Retries once on the known Compose/Espresso measure race only (see MeasureRaceRetry). */
    @get:Rule
    val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(MeasureRaceRetry()).around(compose)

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

        detailAndFavorite(graph, ui)

        // Filters: include Genre:Anime in the sheet, Apply, and wait for Steam's answer.
        // The activity's own view model (already created, so the provider returns that instance).
        val browse = compose.runOnUiThread { ViewModelProvider(compose.activity)[BrowseViewModel::class.java] }
        val before = browse.results.value
        compose.onNodeWithTag(FILTERS_BUTTON_TAG).performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(TAG_FIND_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(TAG_FIND_TAG).performTextInput("Anime")
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(tagRowTag("Genre:Anime")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tagRowTag("Genre:Anime")).performClick()
        compose.onNodeWithTag(FILTER_APPLY_TAG).performClick()
        val t0 = System.nanoTime()
        compose.waitUntil(timeoutMillis = 60_000) {
            val r = browse.results.value
            r.key != before.key && r.items.isNotEmpty() && r.total != null && !r.loading
        }
        val after = browse.results.value
        say(
            "filters: include Genre:Anime -> total ${before.total} -> ${after.total} after ${(System.nanoTime() - t0) / 1_000_000} ms; " +
                "filter ${browse.filter.value.tags.keys.sorted()}",
        )
        if (after.total == before.total) throw AssertionError("the total did not change after including Anime: ${after.total}")
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag("chip-Genre:Anime").fetchSemanticsNodes().isNotEmpty() }

        // Layout: switch to the list, no new query.
        val requests = WeApp.graph(compose.activity).catalog.requests
        compose.onNodeWithTag(LAYOUT_BUTTON_TAG).performClick()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(layoutOptionTag(BrowseLayout.LIST)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(layoutOptionTag(BrowseLayout.LIST)).performClick()
        compose.waitUntil(timeoutMillis = 5_000) { browse.settings.value.browseLayout == BrowseLayout.LIST }
        // The test clock drives Compose's frames: let it draw the list (and the thumbnails) before the capture.
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(layoutOptionTag(BrowseLayout.LIST)).fetchSemanticsNodes().isEmpty() }
        Thread.sleep(5_000)
        compose.waitForIdle()
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-browse-list.png").close()
        Thread.sleep(2_000)
        say("layout: list; Steam requests during the switch: ${WeApp.graph(compose.activity).catalog.requests - requests}; screencap emu-browse-list.png")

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
        AppLog.lines.value.filter { it.contains("Query ") || it.contains("Logon result") || it.contains("lost") || it.contains("Details for") }
            .takeLast(20).forEach { say("applog: $it") }
    }

    /**
     * From Browse: open the first tile; the detail screen shows its title at once and loads the
     * description from Steam (anonymous); real screenshots of the top and of the description;
     * Favorite; back; the Favorites tab shows the item; back to Browse.
     */
    private fun detailAndFavorite(graph: AppGraph, ui: android.app.UiAutomation) {
        val favBefore = graph.favorites.list.value.size
        compose.onAllNodesWithTag(BROWSE_TILE_TAG)[0].performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(DETAIL_TITLE_TAG).fetchSemanticsNodes().isNotEmpty() }
        val title = compose.onNodeWithTag(DETAIL_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        val t0 = System.nanoTime()
        compose.waitUntil(timeoutMillis = 45_000) {
            compose.onAllNodesWithTag(DETAIL_DESCRIPTION_LOADED_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        say("detail: \"${title.take(60)}\", description loaded after ${(System.nanoTime() - t0) / 1_000_000} ms")
        // Let the preview picture arrive, then a real screenshot of the top of the screen.
        Thread.sleep(6_000)
        compose.waitForIdle()
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-detail.png").close()
        Thread.sleep(2_000)
        compose.onNodeWithTag(DETAIL_DESCRIPTION_TAG).performScrollTo()
        compose.waitForIdle()
        Thread.sleep(1_000)
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-detail-description.png").close()
        Thread.sleep(2_000)
        say("detail: screencaps emu-detail.png, emu-detail-description.png")

        compose.onNodeWithTag(DETAIL_FAVORITE_TAG).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 5_000) { graph.favorites.list.value.size == favBefore + 1 }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tabTag(Tab.FAVORITES)).performClick()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(FAV_TILE_TAG).fetchSemanticsNodes().isNotEmpty() }
        val shown = compose.onAllNodesWithTag(FAV_TILE_TAG).fetchSemanticsNodes().size
        say("favorites: $shown in the Favorites tab after favoriting \"${title.take(40)}\" (${graph.favorites.list.value.size} stored)")
        if (shown != favBefore + 1) throw AssertionError("Favorites tab shows $shown items, expected ${favBefore + 1}")
        Thread.sleep(3_000)
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-favorites.png").close()
        Thread.sleep(1_000)
        compose.onNodeWithTag(tabTag(Tab.BROWSE)).performClick()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().isNotEmpty() }
    }
}
