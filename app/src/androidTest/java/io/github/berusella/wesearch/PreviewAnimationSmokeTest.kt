package io.github.berusella.wesearch

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.detail.DETAIL_TITLE_TAG
import io.github.berusella.wesearch.ui.detail.PREVIEW_PAGER_TAG
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The phone bug from stage 5: an animated GIF preview showed Play, but tapping it left a still
 * picture. Opens item [GIF_ITEM] (a Scene whose Workshop preview is a 50-frame GIF, checked with
 * Steam's public details and the image itself), waits until the app has read the cached bytes
 * and called the preview animated, taps the picture (not a small button), and compares two
 * screenshots of the preview 700 ms apart: they must differ. A second tap stops it: two more
 * screenshots must be equal. Real screenshots go to emu-gif-1.png and emu-gif-2.png.
 *
 * After the tap no Compose test call that waits for idle is made (a running animation may never
 * be idle); the test's frame clock is advanced by hand instead ([pump]), since under the test
 * rule recomposition only runs when the test advances it.
 */
@RunWith(AndroidJUnit4::class)
class PreviewAnimationSmokeTest {
    val compose = createAndroidComposeRule<MainActivity>()

    /** Retries once on the known Compose/Espresso measure race only (see MeasureRaceRetry). */
    @get:Rule
    val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(MeasureRaceRetry()).around(compose)

    private fun say(msg: String) = Log.i("WeSmoke", msg)

    @Test
    fun gifPreviewAnimatesWhenTapped() {
        val graph = WeApp.graph(compose.activity)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Wait for the connection (the first tiles), as the Browse test does.
        val up = try {
            compose.waitUntil(timeoutMillis = 90_000) { graph.connection.link.value is io.github.berusella.wesearch.steam.LinkState.Up }
            true
        } catch (e: Throwable) {
            false
        }
        if (!up) {
            say("gif: NO NETWORK PATH TO STEAM; skipping")
            assumeTrue(false)
        }
        // Only log lines from here on count (other tests in this process opened other items).
        val from = AppLog.lines.value.size
        fun newLines() = AppLog.lines.value.drop(from)
        compose.runOnUiThread { graph.openItemRequest.value = GIF_ITEM }
        compose.waitUntil(timeoutMillis = 45_000) { compose.onAllNodesWithTag(DETAIL_TITLE_TAG).fetchSemanticsNodes().isNotEmpty() }
        // The preview arrives through Steam's resizer; the app reads the cached file and logs what it is.
        compose.waitUntil(timeoutMillis = 60_000) { newLines().any { it.contains("Preview 1: ") } }
        val kindLine = newLines().last { it.contains("Preview 1: ") }
        say("gif: $kindLine")
        if (!kindLine.contains("gif animated")) throw AssertionError("the preview was not recognised as animated: $kindLine")

        val node = compose.onAllNodesWithTag(PREVIEW_PAGER_TAG).fetchSemanticsNodes().first()
        val b = node.boundsInWindow
        val loc = IntArray(2)
        compose.runOnUiThread { compose.activity.window.decorView.getLocationOnScreen(loc) }
        val rect = Rect(b.left.toInt() + loc[0], b.top.toInt() + loc[1], b.right.toInt() + loc[0], b.bottom.toInt() + loc[1])
        say("gif: preview at $rect")
        Thread.sleep(1_500)
        val still1 = crop(ui.takeScreenshot(), rect)
        Thread.sleep(700)
        val still2 = crop(ui.takeScreenshot(), rect)
        say("gif: before the tap, frames 700 ms apart differ in ${diff(still1, still2)} sampled pixels (expected 0)")

        // Tap the middle of the picture (a real touch event; no Compose test call after this).
        tap(ui, rect.exactCenterX(), rect.exactCenterY())
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 30_000 && newLines().none { it.contains("Preview animation") }) pump(200)
        val animLine = newLines().lastOrNull { it.contains("Preview animation") } ?: "(no animation line)"
        say("gif: $animLine")
        pump(1_000)
        val a = crop(ui.takeScreenshot(), rect)
        pump(700)
        val c = crop(ui.takeScreenshot(), rect)
        val moving = diff(a, c)
        say("gif: after the tap, frames 700 ms apart differ in $moving sampled pixels")
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-gif-1.png").close()
        pump(700)
        ui.executeShellCommand("screencap -p /data/local/tmp/emu-gif-2.png").close()
        pump(500)
        if (moving == 0) throw AssertionError("the preview did not animate after the tap; $animLine")

        // Tap again: it stops on the still picture.
        tap(ui, rect.exactCenterX(), rect.exactCenterY())
        pump(1_500)
        val s1 = crop(ui.takeScreenshot(), rect)
        pump(700)
        val s2 = crop(ui.takeScreenshot(), rect)
        val after = diff(s1, s2)
        say("gif: after the second tap, frames differ in $after sampled pixels (stopped: ${after == 0})")
        if (after != 0) throw AssertionError("the preview kept moving after the second tap")
    }

    /** Lets [ms] of real time pass while advancing the Compose test clock frame by frame. */
    private fun pump(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(16)
        }
    }

    /** A finger tap at screen coordinates, injected and waited for. */
    private fun tap(ui: android.app.UiAutomation, x: Float, y: Float) {
        val t = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
        down.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        val up = android.view.MotionEvent.obtain(t, t + 60, android.view.MotionEvent.ACTION_UP, x, y, 0)
        up.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        val ok = ui.injectInputEvent(down, true) && ui.injectInputEvent(up, true)
        down.recycle()
        up.recycle()
        say("gif: tap at ($x, $y) injected: $ok")
    }

    private fun crop(full: Bitmap, r: Rect): Bitmap {
        val left = r.left.coerceIn(0, full.width - 1)
        val top = r.top.coerceIn(0, full.height - 1)
        val w = r.width().coerceAtMost(full.width - left).coerceAtLeast(1)
        val h = r.height().coerceAtMost(full.height - top).coerceAtLeast(1)
        return Bitmap.createBitmap(full, left, top, w, h)
    }

    /** Sampled pixels (every 4th in both directions) that differ. */
    private fun diff(x: Bitmap, y: Bitmap): Int {
        var n = 0
        val w = minOf(x.width, y.width)
        val h = minOf(x.height, y.height)
        for (j in 0 until h step 4) for (i in 0 until w step 4) if (x.getPixel(i, j) != y.getPixel(i, j)) n++
        return n
    }

    companion object {
        /** "Swing till Death Portrait": a Scene whose preview is a 256x256 GIF with 50 frames. */
        const val GIF_ITEM = 3428956359L
    }
}
