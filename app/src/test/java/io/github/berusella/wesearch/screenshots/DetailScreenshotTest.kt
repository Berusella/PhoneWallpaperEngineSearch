package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.berusella.wesearch.download.DlButton
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.ui.AppShell
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.components.ToastHost
import io.github.berusella.wesearch.ui.components.ToastState
import io.github.berusella.wesearch.ui.detail.DETAIL_DESCRIPTION_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_SCROLL_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_TABLE_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_TAGS_TAG
import io.github.berusella.wesearch.ui.detail.DetailActions
import io.github.berusella.wesearch.ui.detail.DetailScreen
import io.github.berusella.wesearch.ui.detail.DetailStatus
import io.github.berusella.wesearch.ui.detail.DetailUi
import io.github.berusella.wesearch.ui.detail.DownloadBox
import io.github.berusella.wesearch.ui.detail.DownloadBoxActions
import io.github.berusella.wesearch.ui.favorites.FavoritesActions
import io.github.berusella.wesearch.ui.favorites.FavoritesScreen
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeTheme
import io.github.berusella.wesearch.ui.theme.WeType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The detail screen and the Favorites tab on phone-sized windows, from invented data and the
 * fake image loader. Names: NN_screen_state_width.png.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DetailScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val path = "/storage/emulated/0/Download/WE-Workshop/3900000001"

    private fun setScreen(fontScale: Float = 1f, content: @Composable () -> Unit) {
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
    }

    private fun save(name: String) {
        compose.waitForIdle()
        compose.onNodeWithTag(SHOT).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /** Scrolls the detail screen so the node tagged [tag] starts just under the top bar. */
    private fun scrollTo(scroll: ScrollState, tag: String) {
        compose.waitForIdle()
        // positionInRoot is not clipped to the viewport (boundsInRoot is, for nodes below the fold).
        val top = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y
        val viewport = compose.onNodeWithTag(DETAIL_SCROLL_TAG).fetchSemanticsNode().positionInRoot.y
        val margin = 24f * compose.density.density
        compose.runOnUiThread { scroll.dispatchRawDelta(top - viewport - margin) }
        compose.waitForIdle()
    }

    @Composable
    private fun Detail(
        ui: DetailUi,
        favorite: Boolean = false,
        download: DlButton = DlButton.Ready,
        scroll: ScrollState = remember { ScrollState(0) },
        expanded: Boolean = false,
        confirm: Boolean = false,
        gifPages: Set<Int>? = setOf(0),
    ) = DetailScreen(ui, favorite, download, DetailActions(), scroll = scroll, initialExpanded = expanded, initialConfirm = confirm, gifPages = gifPages)

    private fun ready(item: weworkshop.steam.WorkshopItem, author: String? = null) =
        DetailUi(item.id, base = item.copy(full = null), full = item, status = DetailStatus.READY, author = author)

    // ---- detail ----------------------------------------------------------------------------

    @Test
    @Config(qualifiers = W360)
    fun scene360() {
        setScreen { Detail(ready(DetailFixtures.scene, "Example Studio")) }
        save("50_detail_scene_360")
    }

    @Test
    @Config(qualifiers = W411)
    fun scene411() {
        setScreen { Detail(ready(DetailFixtures.scene, "Example Studio"), favorite = true, download = DlButton.NeedsSignIn) }
        save("51_detail_scene_signin_411")
    }

    @Test
    @Config(qualifiers = W411)
    fun sceneLower411() {
        val scroll = ScrollState(0)
        setScreen { Detail(ready(DetailFixtures.scene, "Example Studio"), favorite = true, scroll = scroll) }
        scrollTo(scroll, DETAIL_TABLE_TAG)
        save("52_detail_scene_table_411")
    }

    @Test
    @Config(qualifiers = W411)
    fun video4k411() {
        setScreen { Detail(ready(DetailFixtures.video4k), download = DlButton.Running("Downloading", 45, false), gifPages = null) }
        save("53_detail_video4k_running_411")
    }

    @Test
    @Config(qualifiers = W360)
    fun web360() {
        setScreen { Detail(ready(DetailFixtures.web), gifPages = null) }
        save("54_detail_web_360")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = W360)
    fun webConfirm360() {
        setScreen { Detail(ready(DetailFixtures.web), confirm = true, gifPages = null) }
        captureScreenRoboImage("build/outputs/roborazzi/55_detail_web_confirm_360.png")
    }

    @Test
    @Config(qualifiers = W360)
    fun tagsAndCollapsedDescription360() {
        val scroll = ScrollState(0)
        setScreen { Detail(ready(DetailFixtures.sceneManyTags), scroll = scroll) }
        scrollTo(scroll, DETAIL_TAGS_TAG)
        save("56_detail_tags30_description_360")
    }

    @Test
    @Config(qualifiers = W411)
    fun descriptionExpanded411() {
        val scroll = ScrollState(0)
        setScreen { Detail(ready(DetailFixtures.scene), scroll = scroll, expanded = true) }
        scrollTo(scroll, DETAIL_DESCRIPTION_TAG)
        save("57_detail_description_expanded_411")
    }

    @Test
    @Config(qualifiers = W360)
    fun loading360() {
        setScreen { Detail(DetailUi(DetailFixtures.scene.id, base = null, status = DetailStatus.LOADING)) }
        save("58_detail_loading_360")
    }

    @Test
    @Config(qualifiers = W360)
    fun errorWithInstantData360() {
        setScreen {
            Detail(
                DetailUi(DetailFixtures.scene.id, base = DetailFixtures.sceneInstant, status = DetailStatus.ERROR, error = "No answer in time."),
            )
        }
        save("59_detail_error_instant_360")
    }

    @Test
    @Config(qualifiers = W360)
    fun notFound360() {
        setScreen {
            Detail(DetailUi(DetailFixtures.gone.id, base = DetailFixtures.gone, status = DetailStatus.NOT_FOUND), favorite = true, gifPages = null)
        }
        save("60_detail_not_found_360")
    }

    @Test
    @Config(qualifiers = W360)
    fun scene360LargeText() {
        setScreen(fontScale = 1.3f) { Detail(ready(DetailFixtures.scene, "Example Studio"), download = DlButton.NeedsStorage) }
        save("61_detail_scene_360_font130")
    }

    /** Every state of the download box, one under the other. */
    @Test
    @Config(qualifiers = W411)
    fun sceneQueued411() {
        setScreen { Detail(ready(DetailFixtures.scene, "Example Studio"), download = DlButton.Queued(2, paused = false)) }
        save("55_detail_scene_queued_411")
    }

    @Test
    @Config(qualifiers = W360)
    fun videoDone360() {
        setScreen {
            Detail(
                ready(DetailFixtures.video4k),
                download = DlButton.Done("$path/Night city drive 4K.mp4", 247_733_830, 14),
                gifPages = null,
            )
        }
        save("63_detail_video_done_360")
    }

    @Test
    @Config(qualifiers = W360_STATES)
    fun downloadStates360() {
        val states = listOf(
            "Ready" to DlButton.Ready,
            "Needs sign-in" to DlButton.NeedsSignIn,
            "Needs All files access" to DlButton.NeedsStorage,
            "Queued, third in line" to DlButton.Queued(3, paused = false),
            "Queued, queue paused" to DlButton.Queued(1, paused = true),
            "Starting" to DlButton.Running("Connecting to Steam", null, false),
            "Cancelling" to DlButton.Running("Downloading", 80, true),
            "Incomplete folder on the phone" to DlButton.Incomplete,
            "Failed" to DlButton.Failed("No progress for 2 minutes (Steam stopped sending). Retry resumes where it left off.", cancelled = false),
            "Needs sign-in (job)" to DlButton.Failed("Steam rejected the saved login (Expired). Sign in again.", cancelled = false, needsSignIn = true),
        )
        setScreen {
            Column(Modifier.fillMaxWidth().padding(horizontal = WeSpacing.section), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((label, s) in states) {
                    Text(label, style = WeType.caption, color = WeColors.text2, modifier = Modifier.padding(top = 6.dp))
                    DownloadBox(s, DownloadBoxActions())
                    HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
                }
            }
        }
        save("62_detail_download_states_360")
    }

    // ---- favorites -------------------------------------------------------------------------

    @Composable
    private fun Favorites(items: List<weworkshop.steam.WorkshopItem>, layout: BrowseLayout, message: String? = null) {
        AppShell(Tab.FAVORITES, onTab = {}) {
            FavoritesScreen(items, layout, message, FavoritesActions(), rememberLazyGridState())
        }
    }

    @Test
    @Config(qualifiers = W360)
    fun favoritesEmpty360() {
        setScreen { Favorites(emptyList(), BrowseLayout.G3) }
        save("64_favorites_empty_360")
    }

    @Test
    @Config(qualifiers = W411)
    fun favoritesGridImported411() {
        setScreen { Favorites(DetailFixtures.favorites, BrowseLayout.G3, message = "12 added, 3 already present, 1 skipped.") }
        save("65_favorites_grid_import_411")
    }

    @Test
    @Config(qualifiers = W360)
    fun favoritesList360() {
        setScreen { Favorites(DetailFixtures.favorites, BrowseLayout.LIST) }
        save("66_favorites_list_360")
    }

    @Test
    @Config(qualifiers = W360)
    fun favoritesUndo360() {
        setScreen {
            val toast = remember { ToastState().apply { show("Removed from favorites", "Undo") {} } }
            Box(Modifier.fillMaxSize()) {
                Favorites(DetailFixtures.favorites.drop(1), BrowseLayout.G2)
                ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = WeSpacing.navHeight), autoHide = false)
            }
        }
        save("67_favorites_undo_360")
    }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val W411 = "w411dp-h822dp-xxhdpi"
        const val W360_STATES = "w360dp-h1500dp-xxhdpi"
    }
}
