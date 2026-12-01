package io.github.berusella.wesearch

import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.SizeFilter
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.browse.BROWSE_COUNT_TAG
import io.github.berusella.wesearch.ui.browse.BROWSE_TILE_TAG
import io.github.berusella.wesearch.ui.browse.BrowseViewModel
import io.github.berusella.wesearch.ui.browse.FILTERS_BUTTON_TAG
import io.github.berusella.wesearch.ui.browse.SIZE_CHIP_TAG
import io.github.berusella.wesearch.ui.filters.FILTER_APPLY_TAG
import io.github.berusella.wesearch.ui.filters.SHEET_LIST_TAG
import io.github.berusella.wesearch.ui.filters.SIZE_CUSTOM_TAG
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The size filter on live anonymous data: opens the filter sheet, types 10 into "Maximum size
 * (MB)", applies, and checks that tiles appear and that every item on screen (the view model's
 * list and the size each tile prints) is at most 10 MB or has no size. Then puts the filter back.
 * Skipped like BrowseSmokeTest when there is no network path to Steam.
 */
@RunWith(AndroidJUnit4::class)
class SizeFilterSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun say(msg: String) = Log.i("WeSmoke", msg)

    private val LIMIT = 10.0

    private val sizeText = Regex("""^(\d+(?:\.\d+)?) (B|KB|MB|GB|TB)$""")

    @Test
    fun maxTenMegabytesShowsOnlySmallTiles() {
        val graph = WeApp.graph(compose.activity)
        val shown = try {
            compose.waitUntil(timeoutMillis = 90_000) { compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().isNotEmpty() }
            true
        } catch (e: Throwable) {
            false
        }
        if (!shown) {
            val link = graph.connection.link.value
            AppLog.lines.value.takeLast(40).forEach { say("applog: $it") }
            if (link is LinkState.Offline || link is LinkState.Connecting) {
                say("SIZE SMOKE: NO NETWORK PATH TO STEAM ($link); skipping the live size-filter check")
                assumeTrue("no network path to Steam: $link", false)
            }
            throw AssertionError("Browse showed no tiles within 90 s; connection: $link")
        }
        val browse = compose.runOnUiThread { ViewModelProvider(compose.activity)[BrowseViewModel::class.java] }
        val before = browse.filter.value
        val requests = graph.catalog.requests

        compose.onNodeWithTag(FILTERS_BUTTON_TAG).performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(SHEET_LIST_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(SHEET_LIST_TAG).performScrollToKey("size")
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(SIZE_CUSTOM_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(SIZE_CUSTOM_TAG).performTextInput("10")
        compose.waitUntil(timeoutMillis = 5_000) { browse.draft.value?.maxSizeMb == LIMIT }
        compose.onNodeWithTag(FILTER_APPLY_TAG).performClick()
        val want = Filters.queryKey(before.copy(maxSizeMb = LIMIT))
        val t0 = System.nanoTime()
        compose.waitUntil(timeoutMillis = 90_000) {
            val r = browse.results.value
            r.key == want && !r.loading && (r.items.isNotEmpty() || r.paused || !r.hasMore)
        }
        // A whole round of large items: ask for the next rounds, as "Load more" does.
        var rounds = 0
        while (browse.results.value.items.isEmpty() && browse.results.value.paused && rounds < 5) {
            rounds++
            compose.runOnUiThread { browse.continueLoading() }
            compose.waitUntil(timeoutMillis = 90_000) { browse.results.value.let { !it.loading && (it.items.isNotEmpty() || it.paused || !it.hasMore) } }
        }
        val r = browse.results.value
        say(
            "size: max 10 MB -> ${r.items.size} items shown, ${r.hidden} larger hidden, total ${r.total}, paused ${r.paused}, " +
                "${graph.catalog.requests - requests} Steam requests, ${(System.nanoTime() - t0) / 1_000_000} ms",
        )
        if (r.items.isEmpty()) throw AssertionError("no items up to 10 MB after ${rounds + 1} rounds (${r.hidden} hidden)")
        val tooBig = r.items.filter { !SizeFilter.keeps(it, LIMIT) }
        if (tooBig.isNotEmpty()) throw AssertionError("items over 10 MB in the list: ${tooBig.map { it.id to it.fileSize }}")
        val unknown = r.items.count { it.fileSize <= 0 }

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(SIZE_CHIP_TAG).fetchSemanticsNodes().isNotEmpty() }
        // What the tiles print: every size token on screen is at most 10 MB (decimal, as RecordLine
        // writes it). The record line speaks its tokens joined by ", " (spokenRecordLine).
        val tiles = compose.onAllNodesWithTag(BROWSE_TILE_TAG).fetchSemanticsNodes()
        // Each tile's record line is one node (clearAndSetSemantics) in the unmerged tree; its
        // description holds the size token ("Scene, 1920×1080, 9.8 MB, ...").
        val recordLines = compose.onAllNodes(
            SemanticsMatcher("record line with a size") { n ->
                n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    .any { d -> d.split(", ").any { sizeText.matches(it.trim()) } }
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val printed = recordLines.mapNotNull { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                .flatMap { it.split(", ") }.firstNotNullOfOrNull { sizeText.matchEntire(it.trim()) }
        }
        if (printed.isEmpty()) throw AssertionError("no tile on screen prints a size; tiles: ${tiles.size}")
        for (m in printed) {
            val n = m.groupValues[1].toDouble()
            val bytes = n * when (m.groupValues[2]) {
                "B" -> 1.0
                "KB" -> 1e3
                "MB" -> 1e6
                "GB" -> 1e9
                else -> 1e12
            }
            if (bytes > 10e6) throw AssertionError("a tile prints ${m.value}, over 10 MB")
        }
        val count = compose.onNodeWithTag(BROWSE_COUNT_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString { it.text }.orEmpty()
        say("size: ${tiles.size} tiles on screen, ${printed.size} print a size (max ${printed.maxOfOrNull { it.value } ?: "-"}), $unknown without a size; count line \"$count\"")
        if (!count.contains("match the other filters")) throw AssertionError("count line doesn't say what Steam's total counts: \"$count\"")

        Thread.sleep(6_000)
        compose.waitForIdle()
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-size-filter.png").close()
        Thread.sleep(2_000)
        say("size: screencap emu-size-filter.png")

        // Leave the app's saved filter as it was for the other tests.
        compose.runOnUiThread { browse.restoreFilter(before) }
        compose.waitUntil(timeoutMillis = 5_000) { browse.filter.value.maxSizeMb == before.maxSizeMb }
    }
}
