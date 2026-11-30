package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.logic.ActiveChips.Kind
import io.github.berusella.wesearch.logic.QuickToggles.Quick
import io.github.berusella.wesearch.logic.TagValue.EXC
import io.github.berusella.wesearch.logic.TagValue.INC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Active chips, the Filters count, the sheet's groups, "Find a tag", the draft, the bar's auto-hide. */
class ChipsAndSheetTest {
    private val def = Filters.DEFAULT_STATE
    private val groups = DEFAULT_GROUPS

    // ---- chips -----------------------------------------------------------------------------

    @Test
    fun defaultStateShowsOnlyEveryoneBecauseMobileCoversSceneAndVideo() {
        val chips = ActiveChips.chips(def)
        assertEquals(listOf(ActiveChips.Chip("Age Rating:Everyone", "Everyone", Kind.INCLUDE)), chips)
        assertTrue(ActiveChips.showClearAll(def, chips))
    }

    @Test
    fun includesFirstThenExcludesSortedByKeyAndQuickTogglesHideTheirTags() {
        var s = Filters.setTag(def, "Genre:Anime", EXC)
        s = QuickToggles.toggleQuick(s, Quick.PORTRAIT).state
        s = Filters.setTag(s, "Miscellaneous:Audio responsive", INC)
        val chips = ActiveChips.chips(s)
        assertEquals(
            listOf("Everyone" to Kind.INCLUDE, "Audio responsive" to Kind.INCLUDE, "Anime" to Kind.EXCLUDE),
            chips.map { it.label to it.kind },
        )
        // Mobile off (one Type tag removed): Scene and Video become chips of their own.
        val noVideo = Filters.setTag(def, "Type:Video", null)
        assertEquals(listOf("Everyone", "Scene"), ActiveChips.chips(noVideo).map { it.label })
        // Portrait with one portrait tag excluded is not "on": every Resolution tag is a chip.
        val partial = Filters.setTag(QuickToggles.toggleQuick(def, Quick.PORTRAIT).state, "Resolution:Portrait 720 x 1280", EXC)
        assertFalse(QuickToggles.quickOn(partial, Quick.PORTRAIT))
        assertEquals(5, ActiveChips.chips(partial).count { it.key!!.startsWith("Resolution:") })
    }

    @Test
    fun matchChipOnlyWithIncludedTagsAndNotForGroup() {
        val any = def.copy(match = "any")
        val chips = ActiveChips.chips(any)
        assertEquals(Kind.MATCH, chips.first().kind)
        assertEquals("Combine: Any tag", chips.first().label)
        // Not "group" any more: Mobile is off, so Scene and Video get chips too.
        assertEquals(listOf("Combine: Any tag", "Everyone", "Scene", "Video"), chips.map { it.label })
        assertEquals("group", ActiveChips.remove(any, chips.first()).match)
        val onlyExcluded = Filters.emptyState().copy(match = "all", tags = mapOf("Genre:Anime" to EXC))
        assertTrue(ActiveChips.chips(onlyExcluded).none { it.kind == Kind.MATCH })
    }

    @Test
    fun sharedAssetGenreNamesCarryTheirGroup() {
        val s = Filters.setTag(Filters.setTag(Filters.emptyState(), "Asset Genre:Anime", INC), "Genre:Anime", EXC)
        val chips = ActiveChips.chips(s)
        assertEquals(listOf("Asset Genre: Anime" to Kind.INCLUDE, "Anime" to Kind.EXCLUDE), chips.map { it.label to it.kind })
        // Removing one leaves the other.
        assertEquals(mapOf("Genre:Anime" to EXC), ActiveChips.remove(s, chips[0]).tags)
        assertEquals("Clock", ActiveChips.tagLabel("Asset Genre:Clock"))
    }

    @Test
    fun clearAllShowsForTextSortOrTagsOnly() {
        val empty = Filters.emptyState()
        assertFalse(ActiveChips.showClearAll(empty))
        assertTrue(ActiveChips.showClearAll(empty.copy(q = "cat")))
        assertFalse(ActiveChips.showClearAll(empty.copy(q = "   ")))
        assertTrue(ActiveChips.showClearAll(empty.copy(sort = "top")))
        assertTrue(ActiveChips.showClearAll(empty.copy(days = "1")))
        assertTrue(ActiveChips.showClearAll(Filters.setTag(empty, "Genre:Anime", EXC)))
    }

    @Test
    fun chipsSpeakTheirState() {
        assertEquals("Excluded Anime. Remove", ActiveChips.Chip("Genre:Anime", "Anime", Kind.EXCLUDE).spoken)
        assertEquals("Included Anime. Remove", ActiveChips.Chip("Genre:Anime", "Anime", Kind.INCLUDE).spoken)
    }

    // ---- the Filters button count ----------------------------------------------------------

    @Test
    fun countIsTagsThatDifferFromTheDefaults() {
        assertEquals(0, Filters.changedFromDefaults(def))
        // Search text, sort and match don't count.
        assertEquals(0, Filters.changedFromDefaults(def.copy(q = "x", sort = "top", match = "any")))
        assertEquals(1, Filters.changedFromDefaults(Filters.setTag(def, "Genre:Anime", EXC)))
        // Removed and flipped defaults count too.
        assertEquals(1, Filters.changedFromDefaults(Filters.setTag(def, "Type:Video", null)))
        assertEquals(1, Filters.changedFromDefaults(Filters.setTag(def, "Type:Video", EXC)))
        assertEquals(3, Filters.changedFromDefaults(Filters.emptyState()))
        // Exclude Anime + Portrait on (5 portrait tags) = 6.
        val s = QuickToggles.toggleQuick(Filters.setTag(def, "Genre:Anime", EXC), Quick.PORTRAIT).state
        assertEquals(6, Filters.changedFromDefaults(s))
        assertEquals(9, Filters.countTags(s))
    }

    @Test
    fun migrateSavedStateOnlyTouchesTheExactOldDefault() {
        val old = RawFilterState(q = "a", tags = mapOf("Age Rating:Everyone" to "inc", "Type:Video" to "inc"))
        assertEquals(mapOf("Type:Scene" to "inc", "Type:Video" to "inc", "Age Rating:Everyone" to "inc"), Filters.migrateSavedState(old)!!.tags)
        assertEquals("a", Filters.migrateSavedState(old)!!.q)
        val more = RawFilterState(tags = mapOf("Type:Video" to "inc", "Age Rating:Everyone" to "inc", "Genre:Anime" to "exc"))
        assertEquals(more, Filters.migrateSavedState(more))
        val flipped = RawFilterState(tags = mapOf("Type:Video" to "exc", "Age Rating:Everyone" to "inc"))
        assertEquals(flipped, Filters.migrateSavedState(flipped))
        assertNull(Filters.migrateSavedState(null))
        assertEquals(RawFilterState(), Filters.migrateSavedState(RawFilterState()))
    }

    // ---- sheet groups ----------------------------------------------------------------------

    private fun sheet(draft: FilterState = def, showWebApp: Boolean = false, expanded: Set<String> = emptySet(), q: String = "") =
        FilterSheetModel.groups(groups, draft, showWebApp, expanded, q)

    @Test
    fun groupsInDisplayOrder() {
        assertEquals(
            listOf("Type", "Age Rating", "Resolution", "Genre", "Category", "Asset Type", "Asset Genre", "Script Type", "Miscellaneous"),
            sheet().map { it.name },
        )
    }

    @Test
    fun resolutionListsPortraitFirstAndCollapsesToEight() {
        val r = sheet().first { it.name == "Resolution" }
        assertEquals(
            listOf(
                "Portrait 1080 x 1920", "Portrait Standard Definition", "Portrait 720 x 1280", "Portrait 2160 x 3840",
                "Portrait 1440 x 2560", "1920 x 1080", "3840 x 2160", "Other resolution",
            ),
            r.rows.map { it.name },
        )
        assertTrue(r.collapsed)
        assertEquals(26, r.collapsibleCount)
        val open = sheet(expanded = setOf("Resolution")).first { it.name == "Resolution" }
        assertFalse(open.collapsed)
        assertEquals(26, open.rows.size)
        assertEquals("Oversized", open.rows.last().name)
    }

    @Test
    fun collapsedGroupKeepsSelectedTagsBeyondTheCut() {
        val d = Filters.setTag(def, "Genre:Retro", EXC)
        val g = sheet(d).first { it.name == "Genre" }
        assertEquals(9, g.rows.size)
        assertEquals("Retro", g.rows.last().name)
        assertEquals(EXC, g.rows.last().value)
        assertEquals(1, g.selected)
        // Most used first.
        assertEquals(listOf("Unspecified", "Anime", "Game"), g.rows.take(3).map { it.name })
    }

    @Test
    fun webAndApplicationBehindTheSwitch() {
        val off = sheet().first()
        assertEquals(listOf("Scene", "Video"), off.rows.map { it.name })
        assertTrue(off.typeExtras)
        assertFalse(off.applicationNote)
        val on = sheet(showWebApp = true).first()
        assertEquals(listOf("Scene", "Video", "Web", "Application"), on.rows.map { it.name })
        val app = on.rows.last()
        assertTrue(app.disabled)
        assertNull(app.total)
        assertTrue(on.applicationNote)
        // A selected Web stays visible with the switch off.
        assertEquals(listOf("Scene", "Video", "Web"), sheet(Filters.setTag(def, "Type:Web", EXC)).first().rows.map { it.name })
        assertEquals(2, sheet().first().selected)
    }

    @Test
    fun findATagIgnoresCaseAndAccentsAndMatchesGroupNames() {
        val anime = sheet(q = "  ÁNIME ")
        assertEquals(listOf("Genre", "Asset Genre"), anime.map { it.name })
        assertEquals(listOf("Genre:Anime"), anime[0].rows.map { it.key })
        assertEquals(listOf("Asset Genre:Anime"), anime[1].rows.map { it.key })
        assertTrue(anime.none { it.collapsed || it.collapsibleCount != null || it.typeExtras })
        // A group name shows the whole group, never collapsed.
        val reso = sheet(q = "resol").single { it.name == "Resolution" }
        assertEquals(26, reso.rows.size)
        // "portrait" matches tag names across the group.
        assertEquals(5, sheet(q = "portrait").single().rows.size)
        assertTrue(sheet(q = "zzzz").isEmpty())
        // Hidden types are not found while the switch is off.
        assertTrue(sheet(q = "web").none { it.name == "Type" })
        assertEquals("cafe", TagFind.fold("Café"))
    }

    @Test
    fun genreAndAssetGenreNeverCrossToggle() {
        val d = FilterDraft(groups)
        d.open(Filters.emptyState())
        d.cycle("Asset Genre:Anime")
        assertEquals(mapOf("Asset Genre:Anime" to INC), d.state.value!!.tags)
        val rows = sheet(d.state.value!!, q = "anime")
        assertEquals(INC, rows.first { it.name == "Asset Genre" }.rows.single().value)
        assertNull(rows.first { it.name == "Genre" }.rows.single().value)
        assertEquals(0, rows.first { it.name == "Genre" }.selected)
    }

    // ---- the draft -------------------------------------------------------------------------

    @Test
    fun draftEditsStayOutOfTheCommittedStateUntilApply() {
        val committed = def.copy(q = "rain", sort = "top")
        val d = FilterDraft(groups)
        assertFalse(d.isOpen)
        d.cycle("Genre:Anime") // closed: ignored
        assertNull(d.state.value)
        d.open(committed)
        d.cycle("Genre:Anime")
        d.cycle("Genre:Anime")
        d.cycle("Resolution:Portrait 1080 x 1920")
        d.setMatch("all")
        d.setMatch("bogus")
        val applied = d.apply()!!
        assertFalse(d.isOpen)
        assertEquals(EXC, applied.tags["Genre:Anime"])
        assertEquals(INC, applied.tags["Resolution:Portrait 1080 x 1920"])
        assertEquals("all", applied.match)
        assertEquals("rain", applied.q)
        assertEquals("top", applied.sort)
        // The committed state object was never touched.
        assertEquals(def.tags, committed.tags)
        assertNull(d.apply())
    }

    @Test
    fun cancelDropsTheDraftAndReopeningStartsFromTheCommittedState() {
        val d = FilterDraft(groups)
        d.open(def)
        d.cycle("Genre:Anime")
        d.cancel()
        assertNull(d.state.value)
        d.open(def)
        assertEquals(def, d.state.value)
    }

    @Test
    fun clearAndDefaultsKeepTextAndSortAndDisabledTagsDontToggle() {
        val d = FilterDraft(groups)
        val start = QuickToggles.toggleQuick(def.copy(q = "x", sort = "recent", match = "any"), Quick.PORTRAIT).state
        d.open(start)
        d.clearAll()
        var s = d.state.value!!
        assertTrue(s.tags.isEmpty() && s.prev.isEmpty())
        assertEquals("group", s.match)
        assertEquals("x", s.q)
        assertEquals("recent", s.sort)
        d.resetToDefaults()
        s = d.state.value!!
        assertEquals(def.tags, s.tags)
        assertEquals("x", s.q)
        d.cycle("Type:Application")
        d.cycle("Genre:NoSuchTag")
        assertEquals(def.tags, d.state.value!!.tags)
    }

    // ---- bar auto-hide ---------------------------------------------------------------------

    @Test
    fun barHidesAfterTravelDownAndReturnsOnShortTravelUp() {
        val b = AutoHideLogic(hideAfter = 24f, showAfter = 12f)
        assertFalse(b.onScroll(10f))
        assertFalse(b.onScroll(10f))
        assertTrue(b.onScroll(10f)) // 30 > 24
        assertTrue(b.onScroll(-5f)) // direction changed, 5 < 12
        assertFalse(b.onScroll(-10f)) // 15 up
        // A reset after a jump made by the app shows it and starts counting again.
        b.onScroll(40f)
        assertTrue(b.hidden)
        b.reset()
        assertFalse(b.hidden)
        assertFalse(b.onScroll(20f))
        assertFalse(b.onScroll(0f))
    }
}
