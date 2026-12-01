package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem

class ResultsLogicTest {
    private fun item(id: Long) = WorkshopItem(
        id = id, title = "t$id", previewUrl = "", type = "Scene", ageRating = null, category = null, tags = emptyList(),
        fileSize = 0, subscriptions = 0, lifetimeSubscriptions = 0, favorited = 0, views = 0, score = null,
        votesUp = null, votesDown = null, timeCreated = 0, timeUpdated = 0, creatorId = 0, creatorName = null, shortDescription = "",
    )

    @Test
    fun dedupeDropsSeenIdsDuplicatesInTheBatchAndZero() {
        val out = ResultsLogic.dedupeItems(setOf(1L, 2L), listOf(item(2), item(3), item(3), item(0), item(4), item(1)))
        assertEquals(listOf(3L, 4L), out.map { it.id })
        assertTrue(ResultsLogic.dedupeItems(emptySet(), emptyList()).isEmpty())
    }

    @Test
    fun trimKeepsEverythingUnderTheCap() {
        val items = (1L..60L).map(::item)
        val pages = listOf(PageMark(30, "c1", true), PageMark(60, "c2", true))
        val t = ResultsLogic.trimForCache(items, pages, 150)
        assertEquals(60, t.items.size)
        assertEquals("c2", t.cursor)
        assertTrue(t.hasMore)
    }

    @Test
    fun trimCutsAtTheLastPageBoundaryUnderTheCap() {
        val items = (1L..180L).map(::item)
        val pages = (1..6).map { PageMark(it * 30, "c$it", it < 6) }
        val t = ResultsLogic.trimForCache(items, pages, 150)
        assertEquals(150, t.items.size)
        assertEquals("c5", t.cursor)
        assertTrue(t.hasMore)
        val odd = ResultsLogic.trimForCache(items, pages, 100)
        assertEquals(90, odd.items.size)
        assertEquals("c3", odd.cursor)
    }

    @Test
    fun trimKeepsTheHiddenCountOfTheKeptPages() {
        val items = (1L..180L).map(::item)
        // Each Steam page left 7 larger items out; the count runs over all pages so far.
        val pages = (1..6).map { PageMark(it * 30, "c$it", true, hidden = it * 7) }
        assertEquals(35, ResultsLogic.trimForCache(items, pages, 150).hidden)
        assertEquals(42, ResultsLogic.trimForCache(items, pages, 200).hidden)
    }

    @Test
    fun trimWithoutAFittingBoundaryKeepsNoCursor() {
        val items = (1L..200L).map(::item)
        val t = ResultsLogic.trimForCache(items, listOf(PageMark(200, "c", true)), 150)
        assertEquals(150, t.items.size)
        assertNull(t.cursor)
        assertFalse(t.hasMore)
    }

    @Test
    fun trimWithNoPages() {
        val t = ResultsLogic.trimForCache(listOf(item(1)), emptyList(), 150)
        assertEquals(1, t.items.size)
        assertNull(t.cursor)
        assertFalse(t.hasMore)
    }

    // The formatting helpers the record line uses (ported in stage 1, checked again against core.js).
    @Test
    fun formattingHelpersMatchCoreJs() {
        assertEquals("1080×1920", RecordLine.resolutionLabel(listOf("Portrait 1080 x 1920")))
        assertEquals("1080×1920", RecordLine.resolutionLabel(listOf("1920 x 1080", "Portrait 1080 x 1920")))
        assertEquals("97%", RecordLine.ratingText(0.97f, 9, 1))
        assertNull(RecordLine.ratingText(0.97f, 5, 4))
        assertEquals("248 MB", RecordLine.formatBytes(247_733_830))
        assertEquals("1.5 MB", RecordLine.formatBytes(1_500_000))
        assertEquals("", RecordLine.formatBytes(0))
        assertEquals("1.1M", RecordLine.compactNumber(1_084_019))
    }
}
