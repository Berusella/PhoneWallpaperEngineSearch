package weworkshop.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expected values follow core.js (WE.logic) for the same inputs. */
class RecordLineTest {
    @Test
    fun compactNumber() {
        assertEquals("0", RecordLine.compactNumber(0))
        assertEquals("950", RecordLine.compactNumber(950))
        assertEquals("1k", RecordLine.compactNumber(1000))
        assertEquals("12.3k", RecordLine.compactNumber(12345))
        assertEquals("100k", RecordLine.compactNumber(99_960))
        assertEquals("999k", RecordLine.compactNumber(999_499))
        assertEquals("1M", RecordLine.compactNumber(999_500))
        assertEquals("1.1M", RecordLine.compactNumber(1_084_019))
        assertEquals("1B", RecordLine.compactNumber(999_500_000))
    }

    @Test
    fun ratingNeedsTenVotes() {
        assertEquals("98%", RecordLine.ratingText(0.9772f, 18102, 372))
        assertNull(RecordLine.ratingText(0.9f, 5, 4))
        assertEquals("90%", RecordLine.ratingText(0.9f, 6, 4))
        assertNull(RecordLine.ratingText(null, 100, 0))
    }

    @Test
    fun formatBytes() {
        assertEquals("", RecordLine.formatBytes(0))
        assertEquals("999 B", RecordLine.formatBytes(999))
        assertEquals("1.5 KB", RecordLine.formatBytes(1500))
        assertEquals("248 MB", RecordLine.formatBytes(247_733_830))
        assertEquals("12.0 MB", RecordLine.formatBytes(12_000_000))
        assertEquals("1.2 GB", RecordLine.formatBytes(1_234_567_890))
    }

    @Test
    fun resolutionLabel() {
        assertEquals("3840×2160", RecordLine.resolutionLabel(listOf("Scene", "3840 x 2160")))
        assertEquals("1080×1920", RecordLine.resolutionLabel(listOf("Portrait 1080 x 1920")))
        // Largest wins; on equal area the Portrait tag.
        assertEquals("3840×2160", RecordLine.resolutionLabel(listOf("1920 x 1080", "3840 x 2160")))
        assertEquals("1080×1920", RecordLine.resolutionLabel(listOf("1920 x 1080", "Portrait 1080 x 1920")))
        assertEquals("Dynamic", RecordLine.resolutionLabel(listOf("Dynamic resolution")))
        assertEquals("Oversized", RecordLine.resolutionLabel(listOf("Oversized")))
        assertEquals("Portrait SD", RecordLine.resolutionLabel(listOf("Portrait Standard Definition")))
        assertEquals("SD", RecordLine.resolutionLabel(listOf("Standard Definition")))
        assertEquals("", RecordLine.resolutionLabel(listOf("Other resolution")))
    }

    @Test
    fun tokensKeepOrderAndMarkWebTypes() {
        val web = item(type = "Web", tags = listOf("Web", "2560 x 1440"), size = 3_400_000, subs = 950, score = null)
        val t = RecordLine.tokens(web)
        assertEquals(listOf(RecordLine.Kind.TYPE, RecordLine.Kind.RESOLUTION, RecordLine.Kind.SIZE, RecordLine.Kind.SUBS), t.map { it.kind })
        assertTrue(t[0].warn)
        assertEquals("[Web] · 2560×1440 · 3.4 MB · 950 subs", RecordLine.text(web))
        assertEquals("App", RecordLine.tokens(item(type = "Application"))[0].text)
    }

    private fun item(type: String?, tags: List<String> = emptyList(), size: Long = 0, subs: Long = 0, score: Float? = null) = WorkshopItem(
        id = 1, title = "t", previewUrl = "", type = type, ageRating = null, category = null, tags = tags, fileSize = size,
        subscriptions = subs, lifetimeSubscriptions = subs, favorited = 0, views = 0, score = score, votesUp = null, votesDown = null,
        timeCreated = 0, timeUpdated = 0, creatorId = 0, creatorName = null, shortDescription = "",
    )
}
