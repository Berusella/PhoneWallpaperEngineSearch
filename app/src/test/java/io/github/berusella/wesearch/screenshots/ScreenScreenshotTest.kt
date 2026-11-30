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
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.berusella.wesearch.download.DownloadState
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
import io.github.berusella.wesearch.ui.DownloadsPlaceholder
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.browse.BrowseActions
import io.github.berusella.wesearch.ui.browse.BrowseScreen
import io.github.berusella.wesearch.ui.browse.LAYOUT_BUTTON_TAG
import io.github.berusella.wesearch.ui.filters.FilterSheetActions
import io.github.berusella.wesearch.ui.filters.FilterSheetHost
import io.github.berusella.wesearch.ui.filters.FilterSheetUiState
import io.github.berusella.wesearch.ui.detail.DetailPlaceholder
import io.github.berusella.wesearch.ui.settings.ScreenActions
import io.github.berusella.wesearch.ui.settings.SettingsScreen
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

    private fun capture(name: String, fontScale: Float = 1f, content: @Composable () -> Unit) {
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
                filter, search, results, link, BrowseActions(), grid,
                layout = layout,
                isDownloaded = { it in BrowseFixtures.downloaded },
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

    @Test
    @Config(qualifiers = W411)
    fun browseList411() = capture("45_browse_list_411") { Browse(loaded, layout = BrowseLayout.LIST, firstIndex = 5) }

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

    @Test
    @Config(qualifiers = W360)
    fun browseFirstLoadG2360() = capture("47_browse_first_load_g2_360") {
        Browse(BrowseResults(key = loaded.key, loading = true, hasMore = true), layout = BrowseLayout.G2)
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

    @Test
    @Config(qualifiers = W360)
    fun downloadsTab360() = capture("20_shell_downloads_360") {
        AppShell(Tab.DOWNLOADS, onTab = {}) { DownloadsPlaceholder(onSettings = {}) }
    }

    @Test
    @Config(qualifiers = W360)
    fun detailPlaceholder360() = capture("21_detail_placeholder_360") {
        DetailPlaceholder(BrowseFixtures.items[3], onBack = {}, onOpenSteam = {})
    }

    private val noActions = ScreenActions(
        signIn = { _, _, _ -> }, submitCode = {}, cancelSignIn = {}, useCodeInstead = {}, retrySavedLogin = {},
        signOut = {}, openSteamApp = {}, openStorageSettings = {}, startDownload = {}, cancelDownload = {},
        deleteFolder = {}, copyLog = {}, clearLog = {},
    )

    private val logLines = listOf(
        "12:00:01.204 WE Search 0.4.1 (1, release) on Android 11 (API 30), Example Phone, ABIs arm64-v8a",
        "12:00:01.388 crypto: BC = org.bouncycastle.jce.provider.BouncyCastleProvider 1.83",
        "12:00:02.913 Logon result (anonymous): OK",
        "12:00:03.702 Query popular 7d, 3 inc, 0 exc, page 1: 30 items of 1733393, more, 789 ms",
        "12:00:09.411 Query popular 7d, 3 inc, 0 exc, next page: 30 items of 1733393, more, 702 ms",
    )

    @Test
    @Config(qualifiers = W411)
    fun settingsSignedOut411() = capture("22_settings_signed_out_411") {
        SettingsScreen(
            version = "0.4.1", conn = ConnState.Anonymous, session = SessionState.SignedOut(), download = DownloadState.Idle,
            logLines = logLines, lastError = null, signingIn = false, storageGranted = false,
            workshopRoot = "/storage/emulated/0/Download/WE-Workshop", actions = noActions, onBack = {},
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun settingsSignedIn360() = capture("23_settings_signed_in_360") {
        SettingsScreen(
            version = "0.4.1", conn = ConnState.SignedIn(12), session = SessionState.SignedIn(12),
            download = DownloadState.Done(2717470446, "/storage/emulated/0/Download/WE-Workshop/2717470446", 14, 10_534_712),
            logLines = logLines + "12:01:10.020 Persona name self-test: OK 10/10", lastError = null, signingIn = false,
            storageGranted = true, workshopRoot = "/storage/emulated/0/Download/WE-Workshop", actions = noActions, onBack = {},
        )
    }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val W411 = "w411dp-h822dp-xxhdpi"
    }
}
