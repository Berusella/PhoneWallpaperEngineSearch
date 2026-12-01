package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.berusella.wesearch.ui.detail.LinkConfirmDialog
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Review D-L4: the question before a description link that leaves Steam opens (invented address). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LinkConfirmScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = "w360dp-h740dp-xxhdpi")
    fun linkConfirm360() {
        compose.setContent {
            WeTheme {
                Box(Modifier.fillMaxSize().background(WeColors.bg))
                LinkConfirmDialog(
                    host = "login-steam.example",
                    url = "https://login-steam.example/openid/login?return=https%3A%2F%2Fsteamcommunity.com%2Fsharedfiles%2Ffiledetails%2F",
                    onDismiss = {},
                    onOpen = {},
                )
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/122_detail_link_confirm_360.png")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = "w360dp-h740dp-xxhdpi", fontScale = 1.3f)
    fun linkConfirm360LargeText() {
        compose.setContent {
            WeTheme {
                Box(Modifier.fillMaxSize().background(WeColors.bg))
                LinkConfirmDialog(host = "www.youtube.com", url = "https://www.youtube.com/watch?v=abcdefghijk", onDismiss = {}, onOpen = {})
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/123_detail_link_confirm_360_font130.png")
    }
}
