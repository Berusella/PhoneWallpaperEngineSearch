package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.logic.ActiveChips.Kind
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.FakeCatalog
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.ui.browse.countText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.RecordLine

/** The size limit: predicate, units, labels, chip, sheet draft, presets and the query key. */
class SizeFilterTest {
    private val def = Filters.DEFAULT_STATE
    private fun sized(bytes: Long) = FakeCatalog.item(1).copy(fileSize = bytes)

    @Test
    fun keepsAtAndBelowTheLimitAndUnknownSizes() {
        assertTrue(SizeFilter.keeps(sized(250_000_000), 250))
        assertFalse(SizeFilter.keeps(sized(250_000_001), 250))
        assertTrue(SizeFilter.keeps(sized(1), 1))
        assertFalse(SizeFilter.keeps(sized(1_000_001), 1))
        assertTrue(SizeFilter.keeps(sized(1_000_000_000), 1000))
        assertFalse(SizeFilter.keeps(sized(1_000_000_001), 1000))
        // Unknown size (0, or nonsense below) is kept.
        assertTrue(SizeFilter.keeps(sized(0), 50))
        assertTrue(SizeFilter.keeps(sized(-1), 50))
        // Any keeps everything.
        assertTrue(SizeFilter.keeps(sized(Long.MAX_VALUE), null))
        // The largest limit doesn't overflow.
        assertTrue(SizeFilter.keeps(sized(999_000_000_000), SizeFilter.MAX_MB))
    }

    @Test
    fun megabytesAreDecimalLikeTheTiles() {
        // RecordLine.formatBytes divides by 1000: a tile that says "250 MB" is within "≤ 250 MB".
        assertEquals("250 MB", RecordLine.formatBytes(250_000_000))
        assertTrue(SizeFilter.keeps(sized(250_000_000), 250))
        assertEquals("50.0 MB", RecordLine.formatBytes(49_999_999))
        assertTrue(SizeFilter.keeps(sized(49_999_999), 50))
        // 52,428,800 bytes (50 MiB) prints as 52.4 MB and is over a 50 MB limit.
        assertEquals("52.4 MB", RecordLine.formatBytes(52_428_800))
        assertFalse(SizeFilter.keeps(sized(52_428_800), 50))
        assertEquals(1_000_000L, SizeFilter.BYTES_PER_MB)
    }

    @Test
    fun labelsAndParsing() {
        assertEquals("50 MB", SizeFilter.label(50))
        assertEquals("1 GB", SizeFilter.label(1000))
        assertEquals("1.5 GB", SizeFilter.label(1500))
        assertEquals("1234 MB", SizeFilter.label(1234))
        assertEquals("≤ 250 MB", SizeFilter.chipLabel(250))
        assertEquals("≤ 1 GB", SizeFilter.chipLabel(1000))
        assertEquals(750, SizeFilter.parseCustom(" 750 "))
        assertNull(SizeFilter.parseCustom(""))
        assertNull(SizeFilter.parseCustom("0"))
        assertNull(SizeFilter.parseCustom("-5"))
        assertNull(SizeFilter.parseCustom("1.5"))
        assertNull(SizeFilter.parseCustom("12345678"))
        assertNull(SizeFilter.parseCustom("1000001"))
        assertEquals(1_000_000, SizeFilter.parseCustom("1000000"))
        assertNull(SizeFilter.hiddenText(0))
        assertEquals("1 larger item hidden", SizeFilter.hiddenText(1))
        assertEquals("1,234 larger items hidden", SizeFilter.hiddenText(1234))
    }

    @Test
    fun chipShowsRemovesAndCounts() {
        val s = Filters.setTag(def, "Genre:Anime", TagValue.EXC).copy(maxSizeMb = 250)
        val chips = ActiveChips.chips(s)
        val size = chips.single { it.kind == Kind.SIZE }
        assertEquals("≤ 250 MB", size.label)
        assertNull(size.key)
        assertEquals("File size ≤ 250 MB. Remove", size.spoken)
        // It comes before the tag chips.
        assertEquals(Kind.SIZE, chips.first().kind)
        val removed = ActiveChips.remove(s, size)
        assertNull(removed.maxSizeMb)
        assertEquals(s.tags, removed.tags)
        assertTrue(ActiveChips.chips(def).none { it.kind == Kind.SIZE })
        // Clear all shows for a size limit alone; the Filters badge counts it.
        val onlySize = def.copy(maxSizeMb = 50)
        assertTrue(ActiveChips.showClearAll(onlySize))
        assertEquals(1, Filters.changedFromDefaults(onlySize))
        assertEquals(0, Filters.changedFromDefaults(def))
        assertNull(Filters.emptyState().maxSizeMb)
    }

    @Test
    fun draftSetsClearsAndResets() {
        val d = FilterDraft()
        d.setMaxSize(100) // closed: ignored
        assertNull(d.state.value)
        d.open(def)
        d.setMaxSize(100)
        assertEquals(100, d.state.value!!.maxSizeMb)
        d.setMaxSize(0) // out of range: ignored
        assertEquals(100, d.state.value!!.maxSizeMb)
        d.setMaxSize(null)
        assertNull(d.state.value!!.maxSizeMb)
        d.setMaxSize(750)
        d.clearAll()
        assertNull(d.state.value!!.maxSizeMb)
        d.setMaxSize(750)
        d.resetToDefaults()
        assertNull(d.state.value!!.maxSizeMb)
        d.setMaxSize(500)
        assertEquals(500, d.apply()!!.maxSizeMb)
    }

    @Test
    fun presetRoundTripAndSummary() {
        val s = def.copy(maxSizeMb = 500)
        val raw = RawPreset.of(Preset("p", "Small", s))
        assertEquals(500, raw.state!!.maxSizeMb)
        assertEquals(s, Presets.sanitizePresets(listOf(raw), DEFAULT_GROUPS).single().state)
        // The web app's preset (no field) gets Any.
        val web = RawPreset("w", "Web", RawFilterState(tags = mapOf("Genre:Anime" to "inc")))
        assertNull(Presets.sanitizePresets(listOf(web)).single().state.maxSizeMb)
        assertEquals("3 tags, Popular: This week, ≤ 500 MB", Presets.summary(s))
        assertEquals("3 tags, Popular: This week", Presets.summary(def))
    }

    @Test
    fun theLimitIsPartOfTheResultKeyButNotOfTheSteamQuery() {
        val a = def.copy(maxSizeMb = 250)
        assertNotEquals(Filters.queryKey(def), Filters.queryKey(a))
        assertNotEquals(Filters.queryKey(a), Filters.queryKey(def.copy(maxSizeMb = 500)))
        assertTrue(Filters.queryKey(a).endsWith("&max_mb=250"))
        assertEquals(Filters.queryKey(def), Filters.steamKey(a))
        assertEquals(Filters.toWorkshopQuery(def), Filters.toWorkshopQuery(a))
        // The web app's search string doesn't change.
        assertEquals(Filters.buildSearchParams(def, "*"), Filters.buildSearchParams(a, "*"))
    }

    @Test
    fun countLineSaysWhatTheTotalCounts() {
        val up = LinkState.Up(user = false, licenses = 0)
        assertEquals("4.8k results", countText(BrowseResults(total = 4812), up))
        assertEquals("4.8k match the other filters", countText(BrowseResults(total = 4812, maxSizeMb = 250), up))
        assertEquals(
            "4.8k match the other filters · 12 larger items hidden",
            countText(BrowseResults(total = 4812, maxSizeMb = 250, hidden = 12), up),
        )
        assertEquals("1 matches the other filters · 1 larger item hidden", countText(BrowseResults(total = 1, maxSizeMb = 50, hidden = 1), up))
        // Without a limit a hidden count can't show (it is always 0 then anyway).
        assertEquals("4.8k results", countText(BrowseResults(total = 4812, hidden = 3), up))
    }
}
