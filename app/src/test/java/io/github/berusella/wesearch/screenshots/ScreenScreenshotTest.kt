package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.TagValue
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.ui.AppShell
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.browse.BrowseActions
import io.github.berusella.wesearch.ui.browse.BrowseScreen
import io.github.berusella.wesearch.ui.browse.LAYOUT_BUTTON_TAG
import io.github.berusella.wesearch.ui.browse.SIZE_CHIP_TAG
import io.github.berusella.wesearch.ui.filters.FilterSheetActions
import io.github.berusella.wesearch.ui.filters.FilterSheetHost
import io.github.berusella.wesearch.ui.filters.FilterSheetUiState
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Whole screens on phone-sized windows (360 x 740 dp and 411 x 822 dp, xxhdpi), driven by
 * fake state and the fake image loader. Names: NN_screen_state_width.png.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScreenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val def = Filters.DEFAULT_STATE
    private val loaded = BrowseResults(
        key = Filters.queryKey(def), items = BrowseFixtures.items, total = BrowseFixtures.TOTAL, hasMore = true,
    )
    private val up = LinkState.Up(user = false, licenses = 0)

    private fun capture(name: String, fontScale: Float = 1f, before: (() -> Unit)? = null, content: @Composable () -> Unit) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                WeTheme {
                    WithFakeImages {
                        Box(Modifier.fillMaxSize().background(WeColors.bg).testTag(SHOT)) { content() }
                    }
                }
            }
        }
        compose.waitForIdle()
        if (before != null) {
            before()
            compose.waitForIdle()
        }
        compose.onNodeWithTag(SHOT).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Composable
    private fun Browse(
        results: BrowseResults,
        link: LinkState = up,
        filter: FilterState = def,
        search: String = filter.q,
        firstIndex: Int = 0,
        shell: Boolean = true,
        layout: BrowseLayout = BrowseLayout.G3,
    ) {
        val grid = rememberLazyGridState(initialFirstVisibleItemIndex = firstIndex)
        val screen = @Composable {
            BrowseScreen(
                filter, search, results, link, BrowseActions(onFavorite = {}), grid,
                layout = layout,
                isDownloaded = { it in BrowseFixtures.downloaded },
                favorites = BrowseFixtures.favorites,
            )
        }
        if (shell) AppShell(Tab.BROWSE, onTab = {}) { screen() } else screen()
    }

    // ---- Browse ------------------------------------------------------------------------

    @Test
    @Config(qualifiers = W360)
    fun browseLoaded360() = capture("10_browse_loaded_360") { Browse(loaded) }

    @Test
    @Config(qualifiers = W411)
    fun browseLoaded411() = capture("11_browse_loaded_411") { Browse(loaded) }

    @Test
    @Config(qualifiers = W360)
    fun browseFirstLoadConnecting360() = capture("12_browse_first_load_connecting_360") {
        Browse(BrowseResults(key = loaded.key, loading = true, hasMore = true), link = LinkState.Connecting(2, withLogin = false))
    }

    @Test
    @Config(qualifiers = W360)
    fun browseListLoadingMore360() = capture("13_browse_list_loading_more_360") {
        Browse(loaded.copy(loading = true), firstIndex = 18, layout = BrowseLayout.LIST)
    }

    @Test
    @Config(qualifiers = W360)
    fun browseEmpty360() = capture("14_browse_empty_360") {
        val f = Filters.setTag(def.copy(q = "a very specific search that matches nothing"), "Genre:Anime", TagValue.EXC)
        Browse(BrowseResults(key = Filters.queryKey(f), total = 0, hasMore = false), filter = f)
    }

    @Test
    @Config(qualifiers = W360)
    fun browseError360() = capture("15_browse_error_360") {
        Browse(BrowseResults(key = loaded.key, error = "Steam refused to query the Workshop: ServiceUnavailable"))
    }

    @Test
    @Config(qualifiers = W360)
    fun browseOfflineFirstLoad360() = capture("16_browse_offline_360") {
        Browse(
            BrowseResults(key = loaded.key, error = "Can't reach Steam (no internet connection)"),
            link = LinkState.Offline("no internet connection", retryAt = 1L),
        )
    }

    @Test
    @Config(qualifiers = W411)
    fun browseOfflineWithCache411() = capture("17_browse_offline_cache_411") {
        Browse(
            loaded.copy(restored = true, error = "Can't reach Steam (no internet connection)", total = 1_733_144),
            link = LinkState.Offline("no internet connection", retryAt = 1L),
            firstIndex = 13,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = W360)
    fun browseSortMenu360() {
        compose.setContent {
            WeTheme { WithFakeImages { Browse(loaded) } }
        }
        compose.onNodeWithTag("sort-menu").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/18_browse_sort_menu_360.png")
    }

    // ---- size limit ------------------------------------------------------------------------

    /** Up to 25 MB with Anime excluded: the chip, and the count line saying what Steam's total counts. */
    private val sized: FilterState = Filters.setTag(def, "Genre:Anime", TagValue.EXC).copy(maxSizeMb = 25.0)
    private val sizedResults = loaded.copy(
        key = Filters.queryKey(sized), items = BrowseFixtures.items.filter { it.fileSize <= 25_000_000 },
        total = 4_812, maxSizeMb = 25.0, hidden = 17,
    )

    @Test
    @Config(qualifiers = W360)
    fun browseSizeChipAndHidden360() = capture("19_browse_size_chip_hidden_360") { Browse(sizedResults, filter = sized) }

    @Test
    @Config(qualifiers = W360)
    fun browseSizeChipAndHidden360LargeText() = capture("20_browse_size_chip_hidden_360_font130", fontScale = 1.3f) {
        Browse(sizedResults.copy(hidden = 1_284), filter = sized)
    }

    /** The chip strip scrolled to the size chip ("≤ 25 MB", no + sign, ×). */
    @Test
    @Config(qualifiers = W360)
    fun browseSizeChipScrolled360() = capture(
        "24_browse_size_chip_scrolled_360",
        before = { compose.onNodeWithTag(SIZE_CHIP_TAG).performScrollTo() },
    ) { Browse(sizedResults, filter = sized) }

    @Test
    @Config(qualifiers = W360)
    fun browseSizeNothingYet360() = capture("21_browse_size_nothing_yet_360") {
        val f = def.copy(maxSizeMb = 0.5)
        Browse(BrowseResults(key = Filters.queryKey(f), total = 1_733_393, hasMore = true, maxSizeMb = 0.5, hidden = 600, paused = true), filter = f)
    }

    @Test
    @Config(qualifiers = W360)
    fun browseSizeKeepLooking360() = capture("22_browse_size_keep_looking_360") {
        val f = def.copy(maxSizeMb = 5.0)
        val small = BrowseFixtures.items.filter { it.fileSize <= 5_000_000 }
        Browse(
            BrowseResults(key = Filters.queryKey(f), items = small, total = 1_733_393, hasMore = true, maxSizeMb = 5.0, hidden = 597, paused = true),
            filter = f, firstIndex = small.size,
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun browseSizeAllLarger360() = capture("23_browse_size_all_larger_360") {
        val f = def.copy(q = "4k ocean", maxSizeMb = 5.0)
        Browse(BrowseResults(key = Filters.queryKey(f), total = 7, hasMore = false, maxSizeMb = 5.0, hidden = 7), filter = f)
    }

    // ---- chips, layouts -------------------------------------------------------------------

    /** Exclude Anime, include Portrait 1080 x 1920 (the phone acceptance case), plus two more. */
    private val chipped: FilterState = run {
        var f = Filters.setTag(def, "Genre:Anime", TagValue.EXC)
        f = Filters.setTag(f, "Resolution:Portrait 1080 x 1920", TagValue.INC)
        f = Filters.setTag(f, "Miscellaneous:Audio responsive", TagValue.INC)
        Filters.setTag(f, "Resolution:Ultrawide Standard Definition", TagValue.EXC)
    }

    @Test
    @Config(qualifiers = W360)
    fun browseChips360() = capture("40_browse_chips_360") {
        Browse(loaded.copy(key = Filters.queryKey(chipped), total = 3_412), filter = chipped)
    }

    @Test
    @Config(qualifiers = W411)
    fun browseChips411() = capture("41_browse_chips_411") {
        Browse(loaded.copy(key = Filters.queryKey(chipped), total = 3_412), filter = chipped)
    }

    /** Large text: sort chip, Mobile and Portrait still whole, the next chip peeking. */
    @Test
    @Config(qualifiers = W360)
    fun browseChips360LargeText() = capture("42_browse_chips_360_font130", fontScale = 1.3f) {
        val f = QuickToggles.toggleQuick(def.copy(q = "夜の桜", sort = "relevance"), QuickToggles.Quick.PORTRAIT).state
        val g = Filters.setTag(f, "Genre:Anime", TagValue.EXC)
        Browse(loaded.copy(key = Filters.queryKey(g), total = 214), filter = g)
    }

    @Test
    @Config(qualifiers = W411)
    fun browseG2411() = capture("43_browse_g2_411") { Browse(loaded, layout = BrowseLayout.G2, firstIndex = 3) }

    @Test
    @Config(qualifiers = W360)
    fun browseList360() = capture("44_browse_list_360") { Browse(loaded, layout = BrowseLayout.LIST) }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = W360)
    fun browseLayoutMenu360() {
        compose.setContent {
            WeTheme { WithFakeImages { Browse(loaded, layout = BrowseLayout.G2) } }
        }
        compose.onNodeWithTag(LAYOUT_BUTTON_TAG).performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/46_browse_layout_menu_360.png")
    }

    /** The real ModalBottomSheet over Browse (its own window), as the phone shows it. */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = W411)
    fun browseWithSheet411() {
        compose.setContent {
            WeTheme {
                WithFakeImages {
                    Browse(loaded.copy(key = Filters.queryKey(chipped)), filter = chipped)
                    FilterSheetHost(chipped, SheetFixtures.presets, false, FilterSheetActions(), FilterSheetUiState())
                }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/48_browse_sheet_open_411.png")
    }

    // ---- shell, detail, settings -------------------------------------------------------

    // Settings moved to Stage6ScreenshotTest (80-83).

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val W411 = "w411dp-h822dp-xxhdpi"
    }
}
