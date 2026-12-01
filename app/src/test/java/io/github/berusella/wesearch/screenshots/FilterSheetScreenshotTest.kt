package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.Preset
import io.github.berusella.wesearch.logic.Presets
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.TagValue
import io.github.berusella.wesearch.ui.filters.FilterSheetActions
import io.github.berusella.wesearch.ui.filters.FilterSheetContent
import io.github.berusella.wesearch.ui.filters.FilterSheetUiState
import io.github.berusella.wesearch.ui.filters.PresetDialog
import io.github.berusella.wesearch.ui.filters.PresetDialogContent
import io.github.berusella.wesearch.ui.filters.SHEET_LIST_TAG
import io.github.berusella.wesearch.ui.filters.SIZE_CUSTOM_TAG
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Invented presets (no real users): a long name, one with search text. */
object SheetFixtures {
    private val def = Filters.DEFAULT_STATE
    val phone: FilterState = QuickToggles.toggleQuick(Filters.setTag(def, "Genre:Anime", TagValue.EXC), QuickToggles.Quick.PORTRAIT).state
    val presets = listOf(
        Preset("p1", "Phone, no anime", phone),
        Preset("p2", "Rainy cities", def.copy(q = "rain city", sort = "top")),
        Preset("p3", "Calm nature videos for the lock screen at night", Filters.setTag(Filters.setTag(Filters.emptyState(), "Type:Video", TagValue.INC), "Genre:Nature", TagValue.INC)),
    )
}

/**
 * The filter sheet's content as the sheet shows it (6 dp top corners on a dimmed screen),
 * rendered inline so every state is deterministic; the real ModalBottomSheet is captured
 * once in ScreenScreenshotTest (48).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FilterSheetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val def = Filters.DEFAULT_STATE

    /** Mixed: Anime excluded, Portrait 1080 x 1920 included, a long name excluded, Everyone kept. */
    private val mixed: FilterState = run {
        var f = Filters.setTag(def, "Genre:Anime", TagValue.EXC)
        f = Filters.setTag(f, "Resolution:Portrait 1080 x 1920", TagValue.INC)
        f = Filters.setTag(f, "Resolution:Ultrawide Standard Definition", TagValue.EXC)
        Filters.setTag(f, "Resolution:3840 x 2160", TagValue.EXC)
    }

    private fun capture(
        name: String,
        draft: FilterState = def,
        ui: FilterSheetUiState = FilterSheetUiState(),
        presets: List<Preset> = emptyList(),
        showWebApp: Boolean = false,
        fontScale: Float = 1f,
        scrollToKey: String? = null,
        dialog: Boolean = false,
        typeSize: String? = null,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                WeTheme {
                    Box(Modifier.fillMaxSize().background(WeColors.bg).testTag(SHOT)) {
                        // The page behind the sheet: the 60 % black scrim over the app.
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
                        FilterSheetContent(
                            draft, presets, showWebApp, FilterSheetActions(), ui,
                            modifier = Modifier.fillMaxSize().padding(top = 36.dp),
                        )
                        if (dialog) {
                            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) { PresetDialogContent(ui, presets, FilterSheetActions(), autoFocus = false) }
                            }
                        }
                    }
                }
            }
        }
        if (scrollToKey != null) compose.onNodeWithTag(SHEET_LIST_TAG).performScrollToKey(scrollToKey)
        if (typeSize != null) compose.onNodeWithTag(SIZE_CUSTOM_TAG).performTextReplacement(typeSize)
        compose.waitForIdle()
        compose.onNodeWithTag(SHOT).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    @Config(qualifiers = W360)
    fun top360() = capture("30_sheet_top_360")

    @Test
    @Config(qualifiers = W411)
    fun top411WithPresets() = capture("31_sheet_top_presets_411", draft = SheetFixtures.phone, presets = SheetFixtures.presets)

    @Test
    @Config(qualifiers = W360)
    fun resolutionExpandedMixed360() = capture(
        "32_sheet_resolution_expanded_mixed_360",
        draft = mixed, ui = FilterSheetUiState(expanded = setOf("Resolution")), scrollToKey = "head-Resolution",
    )

    @Test
    @Config(qualifiers = W360)
    fun findATag360() = capture(
        "33_sheet_find_anime_360",
        draft = Filters.setTag(def, "Asset Genre:Anime", TagValue.INC),
        ui = FilterSheetUiState(query = "anime"),
    )

    @Test
    @Config(qualifiers = W360)
    fun webAppSwitchOn360() = capture("34_sheet_webapp_on_360", draft = Filters.setTag(def, "Type:Web", TagValue.EXC), showWebApp = true)

    @Test
    @Config(qualifiers = W360)
    fun matchAndPresets360() = capture(
        "35_sheet_match_presets_360",
        draft = def.copy(match = "all"), presets = SheetFixtures.presets, scrollToKey = "match",
    )

    @Test
    @Config(qualifiers = W360)
    fun renameDialog360() = capture(
        "36_sheet_rename_dialog_360",
        presets = SheetFixtures.presets, scrollToKey = "presets", dialog = true,
        ui = FilterSheetUiState(dialog = PresetDialog.Rename("p2"), dialogText = "Phone, no anime"),
    )

    @Test
    @Config(qualifiers = W360)
    fun deleteDialog360() = capture(
        "37_sheet_delete_dialog_360",
        presets = SheetFixtures.presets, scrollToKey = "presets", dialog = true,
        ui = FilterSheetUiState(dialog = PresetDialog.Delete("p3")),
    )

    @Test
    @Config(qualifiers = W360)
    fun top360LargeText() = capture("38_sheet_top_360_font130", draft = mixed, fontScale = 1.3f, scrollToKey = "head-Resolution")

    @Test
    @Config(qualifiers = W360)
    fun sizeSection360() = capture("26_sheet_size_5mb_360", draft = def.copy(maxSizeMb = 5.0), scrollToKey = "size")

    @Test
    @Config(qualifiers = W360)
    fun sizeDecimal360LargeText() = capture(
        "27_sheet_size_half_mb_360_font130",
        draft = def.copy(maxSizeMb = 0.5), fontScale = 1.3f, scrollToKey = "size",
    )

    @Test
    @Config(qualifiers = W360)
    fun sizeNoLimitWithPresets360() = capture(
        "28_sheet_size_none_presets_360",
        presets = SheetFixtures.presets + Preset("p4", "Small phone wallpapers", def.copy(maxSizeMb = 5.0)),
    )

    /** A zero typed into the field: the exc outline and the message under it. */
    @Test
    @Config(qualifiers = W360)
    fun sizeInvalid360() = capture("29_sheet_size_invalid_360", scrollToKey = "size", typeSize = "0")

    @Test
    @Config(qualifiers = W411)
    fun saveDialog411() = capture(
        "39_sheet_save_dialog_411",
        presets = SheetFixtures.presets, scrollToKey = "presets", dialog = true,
        ui = FilterSheetUiState(dialog = PresetDialog.Save, dialogText = "rainy CITIES"),
    )

    /** Review D-L11: "1,000" typed into the field is refused with the thousands message. */
    @Test
    @Config(qualifiers = W360)
    fun sizeThousandsSeparator360() = capture("120_sheet_size_thousands_360", scrollToKey = "size", typeSize = "1,000")

    /** Review D-L7: 50 presets and a new name: the limit note, Save disabled. */
    @Test
    @Config(qualifiers = W360)
    fun saveDialogAtTheLimit360() {
        val many = (1..Presets.MAX_PRESETS).map { Preset("m$it", "Preset $it", def) }
        capture(
            "121_sheet_save_dialog_limit_360",
            presets = many, scrollToKey = "presets", dialog = true,
            ui = FilterSheetUiState(dialog = PresetDialog.Save, dialogText = "Night cities"),
        )
    }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val W411 = "w411dp-h822dp-xxhdpi"
    }
}
