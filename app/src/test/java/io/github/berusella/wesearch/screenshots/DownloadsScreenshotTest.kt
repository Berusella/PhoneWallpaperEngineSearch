package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.berusella.wesearch.download.LibraryEntry
import io.github.berusella.wesearch.download.LibraryState
import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.ui.AppShell
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.downloads.DownloadsActions
import io.github.berusella.wesearch.ui.downloads.DownloadsScreen
import io.github.berusella.wesearch.ui.downloads.DownloadsSection
import io.github.berusella.wesearch.ui.downloads.DownloadsUi
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Downloads tab from invented jobs and folders (no real items or users): the queue in
 * every state with the paused banner and the nav badge, empty, the Downloaded list, the delete
 * confirmation, All files access missing, and large text.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DownloadsScreenshotTest {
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

    @Composable
    private fun DownloadsTab(ui: DownloadsUi, section: DownloadsSection, expanded: Set<Long> = emptySet(), delete: Long? = null) {
        AppShell(Tab.DOWNLOADS, onTab = {}, downloadsBadge = DownloadJobs.activeCount(ui.jobs)) {
            DownloadsScreen(ui, section, {}, DownloadsActions(), initialExpanded = expanded, initialDelete = delete)
        }
    }

    private val mixed = DownloadsUi(jobs = DownloadsFixtures.queue, paused = true, library = DownloadsFixtures.library, storageGranted = true, folder = DownloadsFixtures.ROOT)

    @Test
    @Config(qualifiers = TALL360)
    fun queueMixed360() = capture("70_downloads_queue_mixed_360") {
        DownloadsTab(mixed, DownloadsSection.QUEUE, expanded = setOf(DownloadsFixtures.FAILED_ID))
    }

    @Test
    @Config(qualifiers = W411)
    fun queueMixed411() = capture("71_downloads_queue_mixed_411") {
        DownloadsTab(mixed.copy(paused = false, jobs = DownloadsFixtures.queue.filter { it.state != JobState.NEEDS_LOGIN }), DownloadsSection.QUEUE)
    }

    @Test
    @Config(qualifiers = W360)
    fun queueEmpty360() = capture("72_downloads_queue_empty_360") {
        DownloadsTab(mixed.copy(jobs = emptyList(), paused = false), DownloadsSection.QUEUE)
    }

    @Test
    @Config(qualifiers = TALL360)
    fun library360() = capture("73_downloads_library_360") {
        DownloadsTab(mixed.copy(paused = false), DownloadsSection.DOWNLOADED)
    }

    @Test
    @Config(qualifiers = W411)
    fun library411() = capture("74_downloads_library_411") {
        DownloadsTab(mixed.copy(paused = false), DownloadsSection.DOWNLOADED)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = W360)
    fun deleteConfirm360() {
        compose.setContent {
            WeTheme { WithFakeImages { DownloadsTab(mixed.copy(paused = false), DownloadsSection.DOWNLOADED, delete = DownloadsFixtures.SCENE_ID) } }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/75_downloads_delete_confirm_360.png")
    }

    @Test
    @Config(qualifiers = W360)
    fun storageMissing360() = capture("76_downloads_storage_missing_360") {
        DownloadsTab(
            mixed.copy(paused = false, storageGranted = false, library = LibraryState(loaded = true)),
            DownloadsSection.DOWNLOADED,
        )
    }

    @Test
    @Config(qualifiers = W360)
    fun queue360LargeText() = capture("77_downloads_queue_360_font130", fontScale = 1.3f) {
        DownloadsTab(mixed, DownloadsSection.QUEUE)
    }

    companion object {
        private const val SHOT = "shot"
        const val W360 = "w360dp-h740dp-xxhdpi"
        const val W411 = "w411dp-h822dp-xxhdpi"
        const val TALL360 = "w360dp-h1500dp-xxhdpi"
    }
}

/** Invented jobs and folders; ids in the same made-up range as the other fixtures. */
object DownloadsFixtures {
    const val ROOT = "/storage/emulated/0/Download/WE-Workshop"
    const val FAILED_ID = 3_900_000_104L
    const val SCENE_ID = 3_900_000_202L
    private const val T = 1_764_460_800_000L // 30 Nov 2025, ms

    private fun job(n: Long, title: String, state: JobState, type: String = "Scene", size: Long = 120_400_000, block: Job.() -> Job = { this }) =
        Job(
            id = 3_900_000_100L + n, title = title, previewUrl = "fake://thumb/${n.toInt()}", fileSize = size, type = type, state = state,
            createdAt = T, queuedAt = T + n, startedAt = if (state == JobState.QUEUED) null else T + 1000 * n,
            finishedAt = if (state.active) null else T + 2000 * n, attempts = if (state == JobState.QUEUED) 0 else 1,
        ).block()

    val queue: List<Job> = listOf(
        job(1, "Neon rain over a quiet harbour city at midnight, slow camera drift", JobState.RUNNING, size = 247_733_830) {
            copy(phase = Phase.DOWNLOADING, progress = 45.4f)
        },
        job(2, "夜の桜と提灯 Night sakura lanterns 4K", JobState.QUEUED, type = "Video", size = 412_000_000),
        job(3, "Ocean waves, portrait", JobState.QUEUED, type = "Video", size = 34_120_000),
        job(4, "Mecha hangar idle loop", JobState.FAILED, size = 156_000_000) {
            copy(
                attempts = 2,
                errorCode = "stall",
                error = "No progress for 2 minutes (Steam stopped sending). Retry resumes where it left off.",
                log = listOf(
                    "Signed in (login id 1464139778); reading the item",
                    "download started",
                    "chunk  12.0%  14.8 MB",
                    "chunk  31.5%  49.1 MB",
                    "RESULT: FAILED no progress for 120s",
                ),
            )
        },
        job(5, "Removed wallpaper", JobState.NOT_FOUND, size = 0) {
            copy(errorCode = "not_found", error = DownloadJobs.Reasons.NOT_FOUND, fileSize = null)
        },
        job(6, "Koi pond", JobState.NEEDS_LOGIN, size = 75_000_000) {
            copy(errorCode = "token_rejected", error = "Steam rejected the saved login (Expired). Sign in again.")
        },
        job(7, "Aurora timelapse over a frozen lake", JobState.CANCELLED, type = "Video", size = 64_900_000) {
            copy(errorCode = "cancelled", error = DownloadJobs.Reasons.CANCELLED, progress = 62f)
        },
    ).let { list ->
        // One more running job being cancelled would need concurrency 2; show it as the running one's twin instead.
        list + job(8, "Synthwave sunset drive", JobState.RUNNING, type = "Video", size = 71_000_000) {
            copy(phase = Phase.DOWNLOADING, progress = 80f, cancelRequested = true, startedAt = T + 99_000)
        }
    }

    private fun entry(
        n: Long, title: String, type: String?, state: LibraryEntry.State, main: String?, size: Long,
        note: String? = null, guessed: Boolean = false,
    ): LibraryEntry {
        val dir = "$ROOT/${3_900_000_200L + n}"
        return LibraryEntry(
            id = 3_900_000_200L + n, title = title, type = type, state = state, mainFile = main, mainGuessed = guessed, dirPath = dir,
            importPath = if (type == "Scene") dir else main?.let { "$dir/$it" }, previewPath = "fake://thumb/${(n + 10).toInt()}",
            size = size, completedAt = if (state == LibraryEntry.State.INCOMPLETE) null else T - n * 86_400_000L, phoneNote = note,
        )
    }

    val library = LibraryState(
        loaded = true,
        items = listOf(
            entry(1, "Desert highway at dusk", "Video", LibraryEntry.State.COMPLETE, "Desert highway at dusk 1080p.mp4", 52_900_000),
            entry(2, "Moonlit shrine", "Scene", LibraryEntry.State.COMPLETE, "scene.pkg", 33_400_000),
            entry(3, "Lighthouse storm", "Video", LibraryEntry.State.FOUND_ON_DISK, "lighthouse_storm.mp4", 49_800_000),
            entry(4, "Galaxy spiral", "Scene", LibraryEntry.State.INCOMPLETE, "scene.pkg", 140_600_000),
            entry(
                5, "Pixel forest clock", "Web", LibraryEntry.State.FOUND_ON_DISK, "index.html", 3_600_000,
                note = "Web wallpapers are not listed as supported on Android and will probably not work.", guessed = false,
            ),
        ),
    )
}
