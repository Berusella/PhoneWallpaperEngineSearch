package io.github.berusella.wesearch

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.download.ItemFolder
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.downloads.DL_ADD_BUTTON_TAG
import io.github.berusella.wesearch.ui.downloads.DL_ADD_FIELD_TAG
import io.github.berusella.wesearch.ui.downloads.DL_LIB_ROW_TAG
import io.github.berusella.wesearch.ui.downloads.DL_PAUSED_BANNER_TAG
import io.github.berusella.wesearch.ui.downloads.DL_QUEUE_ROW_TAG
import io.github.berusella.wesearch.ui.downloads.DL_SECTION_DONE_TAG
import io.github.berusella.wesearch.ui.downloads.dlDeleteTag
import io.github.berusella.wesearch.ui.tabTag
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Downloads tab on a real device, without an account and without All files access:
 *  - "Add by ID" with a Workshop link queues the item; with no saved login the job goes to
 *    needs_login in its preflight, before any Steam session or content server is asked, and the
 *    queue shows the paused banner (real screenshot emu-downloads-queue.png);
 *  - the Downloaded list reads a fake item folder made for the test in the app's own external
 *    storage (the download folder is pointed there; Download/WE-Workshop would need All files
 *    access, which CI doesn't grant), shows it (emu-downloads-library.png), and Delete with its
 *    confirmation removes the whole folder.
 */
@RunWith(AndroidJUnit4::class)
class DownloadsSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun say(msg: String) = Log.i("WeSmoke", msg)

    private val linkId = 2717470446L
    private val fakeId = 3900000123L
    private val halfId = 3900000124L

    @Test
    fun queueNeedsLoginAndLibraryListsAndDeletes() {
        val graph = WeApp.graph(compose.activity)
        assumeTrue("a saved login exists on this device; the test needs none", !graph.connection.hasLogin.value)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val before = graph.downloadRoot.value

        // A download folder in the app's own storage, with one complete-looking Video item
        // (found on disk: no marker, like a Termux download) and one unfinished Scene.
        val root = File(compose.activity.getExternalFilesDir(null), WorkshopPaths.FOLDER).apply { deleteRecursively(); mkdirs() }
        val dir = File(root, fakeId.toString()).apply { mkdirs() }
        File(dir, "project.json").writeText("""{"title": "Smoke test video", "type": "video", "file": "smoke clip.mp4", "preview": "preview.png"}""")
        File(dir, "smoke clip.mp4").writeBytes(ByteArray(200_000))
        File(dir, ".DepotDownloader").mkdirs()
        File(dir, ".DepotDownloader/depot.config").writeBytes(byteArrayOf(0x0a, 0x08))
        File(dir, "preview.png").outputStream().use { out ->
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3B5246.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val half = File(root, halfId.toString()).apply { mkdirs() }
        File(half, "project.json").writeText("""{"title": "Smoke test scene, unfinished", "type": "scene", "file": "scene.json"}""")
        File(half, "scene.pkg").writeBytes(ByteArray(50_000))
        ItemFolder.open(root, halfId)!!.begin(System.currentTimeMillis())
        graph.downloadRoot.value = root
        graph.library.rescanSoon()

        try {
            // Queue: Add by ID with a Steam link.
            compose.onNodeWithTag(tabTag(Tab.DOWNLOADS)).performClick()
            compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(DL_ADD_FIELD_TAG).fetchSemanticsNodes().isNotEmpty() }
            val connectsBefore = graph.connection.connects
            compose.onNodeWithTag(DL_ADD_FIELD_TAG).performTextInput("https://steamcommunity.com/sharedfiles/filedetails/?id=$linkId")
            compose.onNodeWithTag(DL_ADD_BUTTON_TAG).performClick()
            compose.waitUntil(timeoutMillis = 15_000) { graph.queue.state.value.job(linkId)?.state == JobState.NEEDS_LOGIN }
            compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(DL_PAUSED_BANNER_TAG).fetchSemanticsNodes().isNotEmpty() }
            val job = graph.queue.state.value.job(linkId)!!
            val steamLines = AppLog.lines.value.filter { it.contains("dl $linkId") || it.contains("Item details") }
            say(
                "downloads: add by link -> ${job.state} (${job.errorCode}) \"${job.error}\"; paused ${graph.queue.state.value.paused}; " +
                    "job log ${job.log.size} lines; Steam lines for it ${steamLines.size}; connects during it ${graph.connection.connects - connectsBefore}",
            )
            if (job.errorCode != "no_login") throw AssertionError("expected no_login, got ${job.errorCode}")
            if (job.log.isNotEmpty() || steamLines.isNotEmpty()) throw AssertionError("the job reached Steam: ${job.log} $steamLines")
            if (File(root, linkId.toString()).exists()) throw AssertionError("a folder was created for a job that never ran")
            if (compose.onAllNodesWithTag(DL_QUEUE_ROW_TAG).fetchSemanticsNodes().isEmpty()) throw AssertionError("no queue row")
            Thread.sleep(2_000)
            compose.waitForIdle()
            ui.executeShellCommand("screencap -p /data/local/tmp/emu-downloads-queue.png").close()
            Thread.sleep(1_500)

            // Downloaded: both folders listed; the complete one shows its local preview.
            compose.onNodeWithTag(DL_SECTION_DONE_TAG).performClick()
            compose.waitUntil(timeoutMillis = 10_000) { graph.library.state.value.items.size == 2 }
            compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(DL_LIB_ROW_TAG).fetchSemanticsNodes().isNotEmpty() }
            val lib = graph.library.state.value
            say(
                "downloads: library ${lib.items.size} item(s): " +
                    lib.items.joinToString { "${it.id} ${it.state} ${it.type} ${it.mainFile} ${it.size} B" } +
                    "; downloaded ids ${graph.library.downloadedIds.value}",
            )
            if (graph.library.downloadedIds.value != setOf(fakeId)) throw AssertionError("downloaded ids: ${graph.library.downloadedIds.value}")
            Thread.sleep(2_000)
            compose.waitForIdle()
            ui.executeShellCommand("screencap -p /data/local/tmp/emu-downloads-library.png").close()
            Thread.sleep(1_500)

            // Delete with the confirmation (after the "Queued ... paused" toast is gone: it sits over the list's bottom).
            compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodesWithText("Queued. Downloads are paused until you sign in to Steam.").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag(dlDeleteTag(fakeId)).performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag("dl-delete-confirm").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Delete").performClick()
            compose.waitUntil(timeoutMillis = 10_000) { !dir.exists() && graph.library.state.value.items.none { it.id == fakeId } }
            compose.waitUntil(timeoutMillis = 5_000) { graph.library.state.value.items.map { it.id } == listOf(halfId) }
            say("downloads: deleted ${dir.name} (folder gone: ${!dir.exists()}); ${graph.library.state.value.items.size} item(s) left")
        } finally {
            graph.queue.remove(linkId)
            graph.queue.clearFinished()
            graph.downloadRoot.value = before
            graph.library.rescanSoon()
            root.deleteRecursively()
        }
    }
}
