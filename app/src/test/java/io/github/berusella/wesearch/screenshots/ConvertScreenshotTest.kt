package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.performClick
import io.github.berusella.wesearch.ui.convert.moreTag
import weworkshop.mpkg.HeavyShader
import weworkshop.mpkg.SceneConverter
import io.github.berusella.wesearch.convert.ConversionsState
import io.github.berusella.wesearch.convert.ConvertFailure
import io.github.berusella.wesearch.convert.ConvertRecord
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.convert.ConvertRunning
import io.github.berusella.wesearch.convert.PhoneStates
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.download.ConvertedFile
import io.github.berusella.wesearch.download.DlButton
import io.github.berusella.wesearch.download.LibraryEntry
import io.github.berusella.wesearch.download.LibraryState
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.ui.AppShell
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.convert.QualitySheetContent
import io.github.berusella.wesearch.ui.convert.QualitySheetUi
import io.github.berusella.wesearch.ui.detail.DETAIL_DOWNLOAD_TAG
import io.github.berusella.wesearch.ui.detail.DETAIL_SCROLL_TAG
import io.github.berusella.wesearch.ui.detail.DetailActions
import io.github.berusella.wesearch.ui.detail.DetailScreen
import io.github.berusella.wesearch.ui.detail.DetailStatus
import io.github.berusella.wesearch.ui.detail.DetailUi
import io.github.berusella.wesearch.ui.downloads.DownloadsActions
import io.github.berusella.wesearch.ui.downloads.DownloadsScreen
import io.github.berusella.wesearch.ui.downloads.DownloadsSection
import io.github.berusella.wesearch.ui.downloads.DownloadsUi
import io.github.berusella.wesearch.ui.settings.SettingsActions
import io.github.berusella.wesearch.ui.settings.SettingsScreen
import io.github.berusella.wesearch.ui.settings.SettingsUi
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import weworkshop.mpkg.ConvertProgress
import weworkshop.mpkg.Quality
import weworkshop.mpkg.ScenePlan
import weworkshop.mpkg.Size
import weworkshop.mpkg.PlannedTexture
import weworkshop.mpkg.TexKind

/**
 * The Scene converter's screens from invented items (ids in the fixtures' made-up range, no
 * real wallpapers): Downloaded rows in each conversion state, the quality sheet, the Settings
 * section, and the detail screen's Done box for a Scene, at 360 dp and once at 1.3x text.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ConvertScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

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

    private val root = "/storage/emulated/0/Download/WE-Workshop"
    private val out = "/storage/emulated/0/Download/WE-Mpkg"
    private val t = 1_764_460_800_000L

    private fun scene(n: Long, title: String, converted: Boolean = false) = LibraryEntry(
        id = 3_900_000_400L + n, title = title, type = "Scene", state = LibraryEntry.State.COMPLETE, mainFile = "scene.pkg", mainGuessed = false,
        dirPath = "$root/${3_900_000_400L + n}", importPath = "$root/${3_900_000_400L + n}", previewPath = "fake://thumb/${n.toInt() + 3}",
        size = 31_400_000, completedAt = t - n * 3_600_000, phoneNote = null,
        converted = if (converted) ConvertedFile("${3_900_000_400L + n} - $title.mpkg", "$out/${3_900_000_400L + n} - $title.mpkg", 10_026_472, t) else null,
    )

    private val video = LibraryEntry(
        id = 3_900_000_499L, title = "Ocean waves, portrait", type = "Video", state = LibraryEntry.State.COMPLETE, mainFile = "waves.mp4", mainGuessed = false,
        dirPath = "$root/3900000499", importPath = "$root/3900000499/waves.mp4", previewPath = "fake://thumb/9", size = 34_120_000,
        completedAt = t - 10 * 3_600_000, phoneNote = null,
    )

    private val notConverted = scene(1, "Lantern festival at dusk")
    private val converting = scene(2, "Neon rain over a quiet harbour city")
    private val converted = scene(3, "Puppet theatre", converted = true)
    private val failed = scene(4, "Mecha hangar idle loop")
    private val outdated = scene(5, "Paper boats on a pond", converted = true)

    private val conv = ConversionsState(
        running = ConvertRunning(ConvertRequest(converting.id, converting.title, Quality.AUTO), ConvertProgress(ConvertProgress.Step.TEXTURE, 3, 6)),
        records = mapOf(
            converted.id to ConvertRecord(
                converted.id, converted.converted!!.name, "half", 2, 10_026_472,
                listOf(
                    "Sound removed; Wallpaper Engine on Android is silent.",
                    "2 compressed (DXT) textures converted to plain pictures; the phone's graphics can't read DXT.",
                    "Adjusted 1 shader for the phone's graphics.",
                    HeavyShader.NOTE,
                ),
                t, SceneConverter.REVISION,
            ),
            // made by 0.9 (no revision in converted.json)
            outdated.id to ConvertRecord(outdated.id, outdated.converted!!.name, "auto", 1, 10_026_472, listOf("1 compressed (DXT) texture copied unchanged."), t),
        ),
        failures = mapOf(
            failed.id to ConvertFailure(
                failed.id,
                "Not enough memory for the largest texture (7680 × 4320): it needs about 290 MB, the app can use about 180 MB. Choose Half or Quarter, or close other apps and try again.",
                t,
            ),
        ),
    )

    @Composable
    private fun Downloads(items: List<LibraryEntry>) {
        AppShell(Tab.DOWNLOADS, onTab = {}, downloadsBadge = 0) {
            DownloadsScreen(
                DownloadsUi(jobs = emptyList(), paused = false, library = LibraryState(loaded = true, items = items), storageGranted = true, folder = root, conversions = conv),
                DownloadsSection.DOWNLOADED, {}, DownloadsActions(),
            )
        }
    }

    @Test
    @Config(qualifiers = TALL360)
    fun downloadedStates360() = capture("100_convert_downloaded_states_360") {
        Downloads(listOf(notConverted, converting, converted, outdated, failed, video))
    }

    @Test
    @Config(qualifiers = W360)
    fun downloadedNotConverted360() = capture("101_convert_downloaded_not_converted_360") {
        Downloads(listOf(notConverted, video))
    }

    @Test
    @Config(qualifiers = W360)
    fun downloadedConverted360LargeText() = capture("102_convert_downloaded_converted_360_font130", fontScale = 1.3f) {
        Downloads(listOf(converted))
    }

    @Test
    @Config(qualifiers = W360)
    fun downloadedOutdated360() = capture("108_convert_downloaded_outdated_360") {
        Downloads(listOf(outdated, converted))
    }

    @Test
    @Config(qualifiers = W360)
    fun downloadedOutdated360LargeText() = capture("109_convert_downloaded_outdated_360_font130", fontScale = 1.3f) {
        Downloads(listOf(outdated))
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = W360)
    fun downloadedRowMenu360() {
        compose.setContent { Shot { Downloads(listOf(converted, video)) } }
        compose.onNodeWithTag(moreTag(converted.id)).performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/110_convert_downloaded_row_menu_360.png")
    }

    private val plan = ScenePlan(
        "PKGV0023", 33, 31_400_000,
        listOf(
            PlannedTexture("materials/a.tex", TexKind.MATERIALIZE, Size(3840, 2160), 9_000_000, 9_000_000, 1, true),
            PlannedTexture("materials/b.tex", TexKind.MATERIALIZE, Size(956, 1527), 1_000_000, 1_000_000, 1, true),
        ),
        listOf("sounds/a.mp3"), true,
    )

    @Composable
    private fun Sheet(ui: QualitySheetUi) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))) {
            QualitySheetContent(ui, {}, {}, {}, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }

    @Test
    @Config(qualifiers = W360)
    fun qualitySheet360() = capture("103_convert_quality_sheet_360") {
        Sheet(QualitySheetUi("Puppet theatre", plan, null, Quality.AUTO, 2280))
    }

    @Test
    @Config(qualifiers = W360)
    fun qualitySheetReading360LargeText() = capture("104_convert_quality_sheet_reading_360_font130", fontScale = 1.3f) {
        Sheet(QualitySheetUi("Lantern festival at dusk", null, null, Quality.HALF, 2280))
    }

    @Test
    @Config(qualifiers = TALL360)
    fun settingsSection360() {
        val scroll = ScrollState(0)
        capture("105_convert_settings_section_360") {
            SettingsScreen(
                SettingsUi(
                    versionName = "0.9.130", versionCode = 130, conn = ConnState.Anonymous, session = SessionState.SignedOut(),
                    signingIn = false, activeDownloads = 0, storageGranted = true, folder = root, defaultFolder = root,
                    settings = AppSettings(), imageCacheBytes = 87_400_000, logLines = emptyList(), lastError = null, mpkgFolder = out,
                ),
                SettingsActions(),
                scroll = scroll,
            )
        }
    }

    @Composable
    private fun Detail(scroll: ScrollState, phone: io.github.berusella.wesearch.convert.PhoneState) {
        val item = DetailFixtures.scene
        DetailScreen(
            DetailUi(item.id, base = item.copy(full = null), full = item, status = DetailStatus.READY),
            favorite = false,
            download = DlButton.Done("$root/${item.id}", 31_400_000, 33),
            actions = DetailActions(),
            scroll = scroll,
            gifPages = setOf(0),
            phone = phone,
        )
    }

    private fun scrollToBox(scroll: ScrollState) {
        compose.waitForIdle()
        val top = compose.onNodeWithTag(DETAIL_DOWNLOAD_TAG).fetchSemanticsNode().positionInRoot.y
        val viewport = compose.onNodeWithTag(DETAIL_SCROLL_TAG).fetchSemanticsNode().positionInRoot.y
        compose.runOnUiThread { scroll.dispatchRawDelta(top - viewport - 120f * compose.density.density) }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = W360)
    fun detailSceneNotConverted360() {
        val scroll = ScrollState(0)
        compose.setContent { Shot { Detail(scroll, PhoneStates.of(0, null, ConversionsState())) } }
        scrollToBox(scroll)
        compose.onNodeWithTag(SHOT).captureRoboImage("build/outputs/roborazzi/106_convert_detail_scene_not_converted_360.png")
    }

    @Test
    @Config(qualifiers = W360)
    fun detailSceneConverted360LargeText() {
        val scroll = ScrollState(0)
        val id = DetailFixtures.scene.id
        val file = ConvertedFile("$id - Scene.mpkg", "$out/$id - Scene.mpkg", 30_848_303, t)
        val state = ConversionsState(records = mapOf(id to ConvertRecord(id, file.name, "auto", 1, file.bytes, listOf("Sound removed; Wallpaper Engine on Android is silent."), t, SceneConverter.REVISION)))
        compose.setContent { Shot(1.3f) { Detail(scroll, PhoneStates.of(id, file, state)) } }
        scrollToBox(scroll)
        compose.onNodeWithTag(SHOT).captureRoboImage("build/outputs/roborazzi/107_convert_detail_scene_converted_360_font130.png")
    }

    @Composable
    private fun Shot(fontScale: Float = 1f, content: @Composable () -> Unit) {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
            WeTheme {
                WithFakeImages {
                    Box(Modifier.fillMaxSize().background(WeColors.bg).testTag(SHOT)) { content() }
                }
            }
        }
    }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val TALL360 = "w360dp-h1500dp-xxhdpi"
    }
}
