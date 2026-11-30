package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.download.DlButton
import io.github.berusella.wesearch.logic.BannerTab
import io.github.berusella.wesearch.logic.DetailText
import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.GlobalBanner
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.ui.AppShell
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.browse.BrowseActions
import io.github.berusella.wesearch.ui.browse.BrowseScreen
import io.github.berusella.wesearch.ui.components.AppBanner
import io.github.berusella.wesearch.ui.detail.DetailActions
import io.github.berusella.wesearch.ui.detail.DetailScreen
import io.github.berusella.wesearch.ui.detail.DetailStatus
import io.github.berusella.wesearch.ui.detail.DetailUi
import io.github.berusella.wesearch.ui.detail.PreviewMotion
import io.github.berusella.wesearch.ui.downloads.DownloadsActions
import io.github.berusella.wesearch.ui.downloads.DownloadsScreen
import io.github.berusella.wesearch.ui.downloads.DownloadsSection
import io.github.berusella.wesearch.ui.downloads.DownloadsUi
import io.github.berusella.wesearch.ui.settings.SettingsActions
import io.github.berusella.wesearch.ui.settings.SettingsScreen
import io.github.berusella.wesearch.ui.settings.SettingsUi
import io.github.berusella.wesearch.ui.signin.SignInActions
import io.github.berusella.wesearch.ui.signin.SignInForm
import io.github.berusella.wesearch.ui.signin.SignInScreen
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import weworkshop.steam.AuthMessages

/**
 * Stage 6: Settings, the sign-in screen, the app-wide banners and Detail offline, from invented
 * data (the account name is the fake "example_user"; no real users, tokens or paths with
 * personal data). Names: NN_screen_state_width.png.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class Stage6ScreenshotTest {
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

    // ---- Settings ----------------------------------------------------------------------

    private val root = "/storage/emulated/0/Download/WE-Workshop"

    private fun settingsUi(session: SessionState, conn: ConnState, active: Int = 0, folder: String = root) = SettingsUi(
        versionName = "0.8.120",
        versionCode = 120,
        conn = conn,
        session = session,
        signingIn = false,
        activeDownloads = active,
        storageGranted = true,
        folder = folder,
        defaultFolder = root,
        settings = AppSettings(),
        imageCacheBytes = 87_400_000,
        logLines = listOf(
            "12:00:01.204 WE Search 0.8.120 (120, release) on Android 11 (API 30)",
            "12:00:01.388 zstd self-test: OK",
            "12:00:02.913 Logon result (anonymous): OK",
            "12:00:03.120 Query total 1733144, 30 items",
        ),
        lastError = null,
    )

    @Test
    @Config(qualifiers = TALL360)
    fun settingsSignedOut360() = capture("80_settings_signed_out_360") {
        SettingsScreen(settingsUi(SessionState.SignedOut(), ConnState.Anonymous), SettingsActions())
    }

    @Test
    @Config(qualifiers = TALL411)
    fun settingsSignedIn411() = capture("81_settings_signed_in_411") {
        SettingsScreen(
            settingsUi(SessionState.SignedIn(3), ConnState.SignedIn(3), active = 2, folder = "/storage/emulated/0/Wallpapers/Workshop"),
            SettingsActions(),
        )
    }

    @Test
    @Config(qualifiers = TALL360)
    fun settingsFolderError360() = capture("82_settings_folder_error_360") {
        SettingsScreen(
            settingsUi(SessionState.SignedIn(3), ConnState.SignedIn(3)),
            SettingsActions(),
            folderText = "/storage/emulated/0/Android/data/WE",
            folderError = "Android/data and Android/obb belong to apps. Choose a folder outside Android.",
        )
    }

    @Test
    @Config(qualifiers = TALL360)
    fun settingsLargeText360() = capture("83_settings_signed_out_360_font130", fontScale = 1.3f) {
        SettingsScreen(
            settingsUi(SessionState.SignedOut("Steam rejected the saved login (Expired). Sign in again."), ConnState.NeedsLogin("x")),
            SettingsActions(),
        )
    }

    // ---- Sign-in -------------------------------------------------------------------------

    private fun form(user: String = "example_user", password: String = "not-a-password") =
        SignInForm().apply {
            username = user
            this.password = password
        }

    @Test
    @Config(qualifiers = W360)
    fun signInForm360() = capture("84_signin_password_360") {
        SignInScreen(SessionState.SignedOut(), signingIn = false, actions = SignInActions(), form = remember { form() })
    }

    @Test
    @Config(qualifiers = W360)
    fun signInWrongPassword360() = capture("85_signin_wrong_password_360") {
        SignInScreen(
            SessionState.SignedOut(AuthMessages.describe(`in`.dragonbra.javasteam.enums.EResult.InvalidPassword)),
            signingIn = false, actions = SignInActions(), form = remember { form(password = "") },
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun signInRateLimited360() = capture("86_signin_rate_limited_360") {
        SignInScreen(
            SessionState.SignedOut(AuthMessages.describe(`in`.dragonbra.javasteam.enums.EResult.RateLimitExceeded)),
            signingIn = false, actions = SignInActions(), form = remember { form(password = "") },
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun signInExpired360() = capture("87_signin_expired_360") {
        SignInScreen(
            SessionState.SignedOut(), signingIn = false, actions = SignInActions(), form = remember { form(password = "") },
            expiredReason = "Steam rejected the saved login (Expired). Sign in again.",
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun signInApproval360() = capture("88_signin_waiting_approval_360") {
        SignInScreen(SessionState.AwaitingApproval(CodeKind.DEVICE), signingIn = true, actions = SignInActions())
    }

    @Test
    @Config(qualifiers = W360)
    fun signInCodeWrong360() = capture("89_signin_guard_code_wrong_360") {
        SignInScreen(SessionState.AwaitingCode(CodeKind.DEVICE, null, previousWrong = true), signingIn = true, actions = SignInActions())
    }

    @Test
    @Config(qualifiers = W360)
    fun signInConnectionLost360() = capture("90_signin_connection_lost_360") {
        SignInScreen(SessionState.SignedOut(AuthMessages.CONNECTION_LOST), signingIn = false, actions = SignInActions(), form = remember { form(password = "") })
    }

    @Test
    @Config(qualifiers = W360)
    fun signInWorking360() = capture("91_signin_working_360") {
        SignInScreen(SessionState.Working("Sending username and password", interactive = true), signingIn = true, actions = SignInActions())
    }

    // ---- Banners -------------------------------------------------------------------------

    private val loaded = BrowseResults(key = Filters.queryKey(Filters.DEFAULT_STATE), items = BrowseFixtures.items, total = BrowseFixtures.TOTAL, hasMore = true)

    @Composable
    private fun BrowseWith(banner: GlobalBanner, results: BrowseResults, link: LinkState) {
        val grid = rememberLazyGridState()
        AppShell(Tab.BROWSE, onTab = {}, banner = { AppBanner(banner, BannerTab.BROWSE, {}) }) {
            BrowseScreen(Filters.DEFAULT_STATE, "", results, link, BrowseActions(onFavorite = {}), grid, favorites = BrowseFixtures.favorites)
        }
    }

    @Test
    @Config(qualifiers = W360)
    fun browseTokenExpired360() = capture("92_browse_sign_in_again_360") {
        BrowseWith(GlobalBanner.SIGN_IN_AGAIN, loaded, LinkState.Up(user = false, licenses = 0))
    }

    @Test
    @Config(qualifiers = W360)
    fun browseOfflineCached360() = capture("93_browse_offline_saved_results_360") {
        BrowseWith(
            GlobalBanner.OFFLINE,
            loaded.copy(restored = true, error = "Can't reach Steam (no internet connection)"),
            LinkState.Offline("no internet connection", retryAt = 1L),
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun downloadsTokenExpired360() = capture("94_downloads_sign_in_again_360") {
        val ui = DownloadsUi(
            jobs = DownloadsFixtures.queue, paused = true, library = DownloadsFixtures.library, storageGranted = true,
            folder = DownloadsFixtures.ROOT, pausedBanner = false,
        )
        AppShell(Tab.DOWNLOADS, onTab = {}, downloadsBadge = DownloadJobs.activeCount(ui.jobs), banner = { AppBanner(GlobalBanner.SIGN_IN_AGAIN, BannerTab.DOWNLOADS, {}) }) {
            DownloadsScreen(ui, DownloadsSection.QUEUE, {}, DownloadsActions())
        }
    }

    @Test
    @Config(qualifiers = W360)
    fun downloadsOfflineWaiting360() = capture("95_downloads_offline_waiting_360") {
        val ui = DownloadsUi(
            jobs = DownloadsFixtures.queue, paused = false, library = DownloadsFixtures.library, storageGranted = true,
            folder = DownloadsFixtures.ROOT, waiting = true,
        )
        AppShell(Tab.DOWNLOADS, onTab = {}, downloadsBadge = DownloadJobs.activeCount(ui.jobs), banner = { AppBanner(GlobalBanner.OFFLINE, BannerTab.DOWNLOADS, {}) }) {
            DownloadsScreen(ui, DownloadsSection.QUEUE, {}, DownloadsActions())
        }
    }

    // ---- Detail ----------------------------------------------------------------------------

    @Test
    @Config(qualifiers = W360)
    fun detailOffline360() = capture("96_detail_offline_360") {
        DetailScreen(
            DetailUi(DetailFixtures.scene.id, base = DetailFixtures.sceneInstant, status = DetailStatus.ERROR, error = "No internet connection."),
            favorite = false, download = DlButton.Ready, actions = DetailActions(), offline = true, gifPages = setOf(0),
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun detailStillPreview360() = capture("97_detail_video_still_preview_360") {
        val item = DetailFixtures.video4k
        val motion = remember { mutableStateMapOf(DetailText.previewImages(item).first() to PreviewMotion.STILL) }
        DetailScreen(
            DetailUi(item.id, base = item.copy(full = null), full = item, status = DetailStatus.READY),
            favorite = false, download = DlButton.Ready, actions = DetailActions(), previewMotion = motion,
        )
    }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val TALL360 = "w360dp-h2000dp-xxhdpi"
        const val TALL411 = "w411dp-h1900dp-xxhdpi"
    }
}
