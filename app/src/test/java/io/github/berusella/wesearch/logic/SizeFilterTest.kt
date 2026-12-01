package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.logic.ActiveChips.Kind
import io.github.berusella.wesearch.logic.SizeFilter.Parsed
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

/** The size limit: predicate, units, parsing, labels, chip, sheet draft, presets and the query key. */
class SizeFilterTest {
    private val def = Filters.DEFAULT_STATE
    private fun sized(bytes: Long) = FakeCatalog.item(1).copy(fileSize = bytes)

    @Test
    fun keepsAtAndBelowTheLimitAndUnknownSizes() {
        assertTrue(SizeFilter.keeps(sized(5_000_000), 5.0))
        assertFalse(SizeFilter.keeps(sized(5_000_001), 5.0))
        assertTrue(SizeFilter.keeps(sized(500_000), 0.5))
        assertFalse(SizeFilter.keeps(sized(500_001), 0.5))
        assertTrue(SizeFilter.keeps(sized(1_000), 0.001))
        assertFalse(SizeFilter.keeps(sized(1_001), 0.001))
        // 0.1 MB is 100,000 bytes exactly (no floating-point drift).
        assertEquals(100_000L, SizeFilter.maxBytes(0.1))
        assertEquals(2_300_000L, SizeFilter.maxBytes(2.3))
        // Unknown size (0, or nonsense below) is kept.
        assertTrue(SizeFilter.keeps(sized(0), 5.0))
        assertTrue(SizeFilter.keeps(sized(-1), 5.0))
        // No limit keeps everything.
        assertTrue(SizeFilter.keeps(sized(Long.MAX_VALUE), null))
        assertTrue(SizeFilter.keeps(sized(999_000_000_000), SizeFilter.MAX_MB))
    }

    @Test
    fun megabytesAreDecimalLikeTheTiles() {
        // RecordLine.formatBytes divides by 1000: a tile that says "5.0 MB" is within "≤ 5 MB".
        assertEquals("5.0 MB", RecordLine.formatBytes(5_000_000))
        assertTrue(SizeFilter.keeps(sized(5_000_000), 5.0))
        // 5 MiB prints as 5.2 MB and is over a 5 MB limit.
        assertEquals("5.2 MB", RecordLine.formatBytes(5_242_880))
        assertFalse(SizeFilter.keeps(sized(5_242_880), 5.0))
        assertEquals("500 KB", RecordLine.formatBytes(500_000))
        assertTrue(SizeFilter.keeps(sized(500_000), 0.5))
        assertEquals(1_000_000L, SizeFilter.BYTES_PER_MB)
    }

    @Test
    fun parsesWholeNumbersAndDecimalsAndRejectsTheRest() {
        assertEquals(Parsed.Empty, SizeFilter.parse(""))
        assertEquals(Parsed.Empty, SizeFilter.parse("  "))
        assertEquals(Parsed.Value(5.0), SizeFilter.parse("5"))
        assertEquals(Parsed.Value(20.0), SizeFilter.parse(" 20 "))
        assertEquals(Parsed.Value(0.5), SizeFilter.parse("0.5"))
        assertEquals(Parsed.Value(0.5), SizeFilter.parse(".5"))
        assertEquals(Parsed.Value(0.5), SizeFilter.parse("0,5"))
        assertEquals(Parsed.Value(5.0), SizeFilter.parse("5."))
        assertEquals(Parsed.Value(0.001), SizeFilter.parse("0.001"))
        assertEquals(Parsed.Value(1_000_000.0), SizeFilter.parse("1000000"))
        assertEquals(Parsed.Value(2.5), SizeFilter.parse("2.50"))
        for (bad in listOf("0", "0.0", "-5", "-0.5", "abc", "5MB", "1.2.3", ".", "0.0001", "1000001", "1e3")) {
            assertTrue(bad, SizeFilter.parse(bad) is Parsed.Invalid)
        }
        assertEquals(Parsed.Invalid("Enter a size above 0 MB."), SizeFilter.parse("0"))
        assertEquals(Parsed.Invalid("Enter a size above 0 MB."), SizeFilter.parse("-5"))
        assertEquals(Parsed.Invalid("Enter a number of MB, like 5 or 0.5."), SizeFilter.parse("abc"))
    }

    @Test
    fun cleanAndLabels() {
        assertEquals(5.0, SizeFilter.clean(5.0))
        assertEquals(0.5, SizeFilter.clean(0.5))
        assertEquals(0.123, SizeFilter.clean(0.12345))
        assertNull(SizeFilter.clean(0.0))
        assertNull(SizeFilter.clean(-1.0))
        assertNull(SizeFilter.clean(0.0004))
        assertNull(SizeFilter.clean(Double.NaN))
        assertNull(SizeFilter.clean(Double.POSITIVE_INFINITY))
        assertNull(SizeFilter.clean(2_000_000.0))
        assertNull(SizeFilter.clean(null))
        assertEquals("5", SizeFilter.number(5.0))
        assertEquals("0.5", SizeFilter.number(0.5))
        assertEquals("1500", SizeFilter.number(1500.0))
        assertEquals("≤ 5 MB", SizeFilter.chipLabel(5.0))
        assertEquals("≤ 0.5 MB", SizeFilter.chipLabel(0.5))
        assertEquals("≤ 250 MB", SizeFilter.chipLabel(250.0))
        assertNull(SizeFilter.hiddenText(0))
        assertEquals("1 larger item hidden", SizeFilter.hiddenText(1))
        assertEquals("1,234 larger items hidden", SizeFilter.hiddenText(1234))
    }

    @Test
    fun chipShowsRemovesAndCounts() {
        val s = Filters.setTag(def, "Genre:Anime", TagValue.EXC).copy(maxSizeMb = 5.0)
        val chips = ActiveChips.chips(s)
        val size = chips.single { it.kind == Kind.SIZE }
        assertEquals("≤ 5 MB", size.label)
        assertNull(size.key)
        assertEquals("File size ≤ 5 MB. Remove", size.spoken)
        assertEquals(Kind.SIZE, chips.first().kind)
        assertEquals("≤ 0.5 MB", ActiveChips.chips(def.copy(maxSizeMb = 0.5)).single { it.kind == Kind.SIZE }.label)
        val removed = ActiveChips.remove(s, size)
        assertNull(removed.maxSizeMb)
        assertEquals(s.tags, removed.tags)
        assertTrue(ActiveChips.chips(def).none { it.kind == Kind.SIZE })
        // Clear all shows for a size limit alone; the Filters badge counts it.
        val onlySize = def.copy(maxSizeMb = 5.0)
        assertTrue(ActiveChips.showClearAll(onlySize))
        assertEquals(1, Filters.changedFromDefaults(onlySize))
        assertEquals(0, Filters.changedFromDefaults(def))
        assertNull(Filters.emptyState().maxSizeMb)
    }

    @Test
    fun draftSetsClearsAndResets() {
        val d = FilterDraft()
        d.setMaxSize(5.0) // closed: ignored
        assertNull(d.state.value)
        d.open(def)
        d.setMaxSize(5.0)
        assertEquals(5.0, d.state.value!!.maxSizeMb)
        d.setMaxSize(0.0) // not a limit: ignored
        d.setMaxSize(-2.0)
        assertEquals(5.0, d.state.value!!.maxSizeMb)
        d.setMaxSize(null)
        assertNull(d.state.value!!.maxSizeMb)
        d.setMaxSize(0.5)
        d.clearAll()
        assertNull(d.state.value!!.maxSizeMb)
        d.setMaxSize(0.5)
        d.resetToDefaults()
        assertNull(d.state.value!!.maxSizeMb)
        d.setMaxSize(20.0)
        assertEquals(20.0, d.apply()!!.maxSizeMb)
    }

    @Test
    fun presetRoundTripAndSummary() {
        val s = def.copy(maxSizeMb = 0.5)
        val raw = RawPreset.of(Preset("p", "Tiny", s))
        assertEquals(0.5, raw.state!!.maxSizeMb)
        assertEquals(s, Presets.sanitizePresets(listOf(raw), DEFAULT_GROUPS).single().state)
        // The web app's preset (no field) gets no limit.
        val web = RawPreset("w", "Web", RawFilterState(tags = mapOf("Genre:Anime" to "inc")))
        assertNull(Presets.sanitizePresets(listOf(web)).single().state.maxSizeMb)
        assertEquals("3 tags, Popular: This week, ≤ 0.5 MB", Presets.summary(s))
        assertEquals("3 tags, Popular: This week", Presets.summary(def))
    }

    @Test
    fun theLimitIsPartOfTheResultKeyNotOfTheWebAppsSearch() {
        val a = def.copy(maxSizeMb = 5.0)
        assertNotEquals(Filters.queryKey(def), Filters.queryKey(a))
        assertNotEquals(Filters.queryKey(a), Filters.queryKey(def.copy(maxSizeMb = 0.5)))
        assertTrue(Filters.queryKey(a).endsWith("&max_mb=5"))
        assertTrue(Filters.queryKey(def.copy(maxSizeMb = 0.5)).endsWith("&max_mb=0.5"))
        // Every limit shares one Steam query (pages of 100), different from the unlimited one.
        assertEquals(Filters.steamKey(a), Filters.steamKey(def.copy(maxSizeMb = 0.5)))
        assertNotEquals(Filters.steamKey(def), Filters.steamKey(a))
        assertEquals(Filters.LIMITED_PER_PAGE, Filters.steamPerPage(a))
        assertEquals(Filters.PER_PAGE, Filters.steamPerPage(def))
        // The web app's search string doesn't change.
        assertEquals(Filters.buildSearchParams(def, "*"), Filters.buildSearchParams(a, "*"))
        // Sanitizing keeps a decimal limit.
        assertEquals(0.5, Filters.sanitizeState(RawFilterState(maxSizeMb = 0.5)).maxSizeMb)
        assertNull(Filters.sanitizeState(RawFilterState(maxSizeMb = 0.0)).maxSizeMb)
    }

    @Test
    fun countLineSaysWhatTheTotalCounts() {
        val up = LinkState.Up(user = false, licenses = 0)
        assertEquals("4.8k results", countText(BrowseResults(total = 4812), up))
        assertEquals("4.8k match the other filters", countText(BrowseResults(total = 4812, maxSizeMb = 5.0), up))
        assertEquals(
            "4.8k match the other filters · 12 larger items hidden",
            countText(BrowseResults(total = 4812, maxSizeMb = 5.0, hidden = 12), up),
        )
        assertEquals("1 matches the other filters · 1 larger item hidden", countText(BrowseResults(total = 1, maxSizeMb = 5.0, hidden = 1), up))
        assertEquals("4.8k results", countText(BrowseResults(total = 4812, hidden = 3), up))
    }

    @Test
    fun thousandsSeparatorsAreRefusedNotReadAsDecimals() { // review D-L11
        for (t in listOf("1,000", "1.000", "12,500", "250.000", " 1,000 ", "2.500")) {
            assertEquals(t, Parsed.Invalid(SizeFilter.THOUSANDS_MESSAGE), SizeFilter.parse(t))
        }
        // Real decimals still work, also with three places after a zero.
        assertEquals(Parsed.Value(0.125), SizeFilter.parse("0,125"))
        assertEquals(Parsed.Value(0.5), SizeFilter.parse("0.500"))
        assertEquals(Parsed.Value(1.25), SizeFilter.parse("1,25"))
        assertEquals(Parsed.Value(1000.0), SizeFilter.parse("1000"))
        assertEquals(Parsed.Value(1000.5), SizeFilter.parse("1000.5"))
        // Four digits before the separator can't be a thousands group of this kind.
        assertEquals(Parsed.Value(1000.125), SizeFilter.parse("1000.125"))
    }

    @Test
    fun aLimitTheAppWritesIsNeverFlagged() { // review 2C-L5
        // A saved or preset limit with three decimals is shown as the app writes it, without the thousands line.
        for (mb in listOf(1.125, 12.345, 999.999, 2.346, 1.0, 5.0, 0.125, 1000.125)) {
            assertEquals(SizeFilter.Field(SizeFilter.number(mb), null), SizeFilter.field("", mb))
        }
        assertEquals(SizeFilter.Field("1.125", null), SizeFilter.field("", SizeFilter.clean(1.1250001)))
        // Text the field set stays as typed and is fine.
        assertEquals(SizeFilter.Field("5.0", null), SizeFilter.field("5.0", 5.0))
        // Typed by the user, a separator before three digits is still refused, not read as 1 MB.
        for (t in listOf("1,000", "1.000", "1.125")) {
            assertEquals(t, SizeFilter.Field(t, SizeFilter.THOUSANDS_MESSAGE), SizeFilter.field(t, 2.0))
        }
        // Other wrong entries keep their message; an empty field with no limit is empty.
        assertEquals("0", SizeFilter.field("0", 2.0).text)
        assertNotEquals(null, SizeFilter.field("0", 2.0).problem)
        assertEquals(SizeFilter.Field("", null), SizeFilter.field("", null))
        // Stale typed text (the limit was changed elsewhere) gives way to the committed limit.
        assertEquals(SizeFilter.Field("1.125", null), SizeFilter.field("7", 1.125))
    }
}
