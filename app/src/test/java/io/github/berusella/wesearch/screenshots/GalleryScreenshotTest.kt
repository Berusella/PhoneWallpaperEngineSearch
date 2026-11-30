package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the component gallery on the JVM (Robolectric native graphics, no emulator) and
 * writes PNGs to app/build/outputs/roborazzi/ when run with `recordRoborazziDebug`. CI
 * uploads them as the `screenshots` artifact. Widths: 360 dp (small phones) and 411 dp
 * (the target phone); the windows are tall so a whole gallery page fits in one PNG.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class GalleryScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                WeTheme {
                    Box(Modifier.fillMaxWidth().background(WeColors.bg).testTag(SHOT)) { content() }
                }
            }
        }
        compose.onNodeWithTag(SHOT).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    @Config(qualifiers = W360)
    fun items360() = capture("01_gallery_items_360") { GalleryItems() }

    @Test
    @Config(qualifiers = W411)
    fun items411() = capture("02_gallery_items_411") { GalleryItems() }

    @Test
    @Config(qualifiers = W360)
    fun controls360() = capture("03_gallery_controls_360") { GalleryControls() }

    @Test
    @Config(qualifiers = W411)
    fun controls411() = capture("04_gallery_controls_411") { GalleryControls() }

    /** Large text (Android's font size setting at 1.3x) on the narrow width. */
    @Test
    @Config(qualifiers = W360)
    fun items360LargeText() = capture("05_gallery_items_360_font130", fontScale = 1.3f) { GalleryItems() }

    @Test
    @Config(qualifiers = W360)
    fun controls360LargeText() = capture("06_gallery_controls_360_font130", fontScale = 1.3f) { GalleryControls() }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h1600dp-xxhdpi"
        const val W411 = "w411dp-h1600dp-xxhdpi"
    }
}
