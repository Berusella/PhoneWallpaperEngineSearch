package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.logic.TagValue.EXC
import io.github.berusella.wesearch.logic.TagValue.INC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** core.js sanitizePresets / savePreset / renamePreset / deletePreset, case by case. */
class PresetsTest {
    private val def = Filters.DEFAULT_STATE
    private val anime = Filters.setTag(def, "Genre:Anime", EXC)

    @Test
    fun sanitizeDropsNonListsAndNamelessEntries() {
        assertEquals(emptyList<Preset>(), Presets.sanitizePresets(null))
        val out = Presets.sanitizePresets(
            listOf(
                null,
                RawPreset(id = "a", name = "  ", state = RawFilterState()),
                RawPreset(id = null, name = "No id", state = null),
                RawPreset(id = "b", name = "  Phone  ", state = RawFilterState(sort = "top", tags = mapOf("Genre:Anime" to "exc"))),
            ),
        )
        assertEquals(listOf("No id", "Phone"), out.map { it.name })
        // The id falls back to the (raw) name, as `String(p.id || p.name)` does.
        assertEquals("No id", out[0].id)
        assertEquals(def, out[0].state)
        assertEquals("b", out[1].id)
        assertEquals("top", out[1].state.sort)
        assertEquals(mapOf("Genre:Anime" to EXC), out[1].state.tags)
    }

    @Test
    fun sanitizeLooksAtFiftyEntriesAndCutsNamesToSixty() {
        val raw = (1..60).map { RawPreset(id = "$it", name = "p$it") }
        assertEquals(Presets.MAX_PRESETS, Presets.sanitizePresets(raw).size)
        val long = "x".repeat(80)
        assertEquals(60, Presets.sanitizePresets(listOf(RawPreset("1", long))).single().name.length)
    }

    @Test
    fun sanitizeWithGroupsDropsUnknownAndDisabledTags() {
        val raw = RawPreset(
            "1", "Mixed",
            RawFilterState(tags = mapOf("Genre:Anime" to "inc", "Genre:Nope" to "inc", "Type:Application" to "inc", "Odd:" to "inc")),
        )
        assertEquals(mapOf("Genre:Anime" to INC), Presets.sanitizePresets(listOf(raw), DEFAULT_GROUPS).single().state.tags)
        // Without groups only the shape is checked.
        assertEquals(3, Presets.sanitizePresets(listOf(raw)).single().state.tags.size)
    }

    @Test
    fun saveAppendsAndReplacesByNameInAnyCase() {
        var list = Presets.savePreset(emptyList(), " Phone ", anime, "id1")
        assertEquals(listOf(Preset("id1", "Phone", anime)), list)
        list = Presets.savePreset(list, "Wide", def, "id2")
        assertEquals(listOf("Phone", "Wide"), list.map { it.name })
        // Same name, other case: overwritten in place, keeps its id, takes the new spelling.
        val portrait = QuickToggles.toggleQuick(def, QuickToggles.Quick.PORTRAIT).state
        val replaced = Presets.savePreset(list, "PHONE", portrait, "id3")
        assertEquals(listOf("id1", "id2"), replaced.map { it.id })
        assertEquals("PHONE", replaced[0].name)
        assertEquals(portrait, replaced[0].state)
        assertEquals(list[1], replaced[1])
    }

    @Test
    fun blankNamesChangeNothing() {
        val list = Presets.savePreset(emptyList(), "A", def, "1")
        assertSame(list, Presets.savePreset(list, "   ", anime, "2"))
        assertSame(list, Presets.savePreset(list, null, anime, "2"))
        assertSame(list, Presets.renamePreset(list, "1", " "))
    }

    @Test
    fun saveStopsAtTheCap() {
        var list = emptyList<Preset>()
        for (i in 1..Presets.MAX_PRESETS) list = Presets.savePreset(list, "p$i", def, "$i")
        assertSame(list, Presets.savePreset(list, "one more", def, "x"))
        // Replacing still works at the cap.
        assertEquals(anime, Presets.savePreset(list, "P1", anime, "x")[0].state)
    }

    @Test
    fun renameAndDeleteByIdOnly() {
        val list = Presets.savePreset(Presets.savePreset(emptyList(), "A", def, "1"), "B", anime, "2")
        val renamed = Presets.renamePreset(list, "2", "  Bee\n")
        assertEquals(listOf("A", "Bee"), renamed.map { it.name })
        assertEquals(anime, renamed[1].state)
        assertEquals(list, Presets.renamePreset(list, "missing", "Z"))
        assertEquals(listOf("2"), Presets.deletePreset(list, "1").map { it.id })
        assertEquals(list, Presets.deletePreset(list, "missing"))
    }

    @Test
    fun namesAreCleanedOfControlCharactersAndCutWithoutSplittingAPair() {
        assertEquals("Two words", Presets.cleanName("Two\twords\n"))
        assertEquals("a b", Presets.cleanName("a    b"))
        val emoji = "x".repeat(59) + "😀"
        val cut = Presets.cleanName(emoji)
        assertEquals("x".repeat(59), cut)
        assertTrue(cut.none { Character.isSurrogate(it) })
    }

    @Test
    fun findIsCaseInsensitive() {
        val list = Presets.savePreset(emptyList(), "Phone", def, "1")
        assertEquals("1", Presets.find(list, " phone ")?.id)
        assertNull(Presets.find(list, "tablet"))
        assertNull(Presets.find(list, ""))
    }

    @Test
    fun summaryLikePresetSummary() {
        assertEquals("3 tags, Popular: This week", Presets.summary(def))
        assertEquals("1 tag, Top rated, \"cat\"", Presets.summary(Filters.emptyState().copy(sort = "top", q = " cat ", tags = mapOf("Genre:Anime" to INC))))
    }

    @Test
    fun fullListIsReportedForNewNamesOnly() { // review D-L7
        val full = (1..Presets.MAX_PRESETS).map { Preset("id$it", "P$it", def) }
        assertTrue(Presets.isFullFor(full, "New one"))
        // Replacing one by name still works, so that is not "full".
        assertEquals(false, Presets.isFullFor(full, "p7"))
        assertEquals(false, Presets.isFullFor(full.drop(1), "New one"))
        assertSame(full, Presets.savePreset(full, "New one", anime, "x"))
    }
}
