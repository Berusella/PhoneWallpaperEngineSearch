package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.logic.QuickToggles.Quick
import io.github.berusella.wesearch.logic.TagValue.EXC
import io.github.berusella.wesearch.logic.TagValue.INC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.GroupTag
import weworkshop.steam.MatchMode
import weworkshop.steam.WorkshopSort

/** The core.js WE.logic filter functions, case by case as the JavaScript defines them. */
class FilterLogicTest {
    private val def = Filters.DEFAULT_STATE

    @Test
    fun defaultStateIsSceneVideoEveryone() {
        assertEquals("", def.q)
        assertEquals("popular", def.sort)
        assertEquals("7", def.days)
        assertEquals("group", def.match)
        assertEquals(mapOf("Type:Scene" to INC, "Type:Video" to INC, "Age Rating:Everyone" to INC), def.tags)
        assertTrue(def.prev.isEmpty())
        assertTrue(Filters.emptyState().tags.isEmpty())
        assertEquals("popular", Filters.emptyState().sort)
    }

    @Test
    fun tagKeyAndSplitKeySplitOnTheFirstColon() {
        assertEquals("Asset Genre:Anime", Filters.tagKey("Asset Genre", "Anime"))
        assertEquals("Asset Genre" to "Anime", Filters.splitKey("Asset Genre:Anime"))
        assertEquals("Misc" to "a:b", Filters.splitKey("Misc:a:b"))
        assertEquals("" to "NoColon", Filters.splitKey("NoColon"))
    }

    @Test
    fun triStateCyclesOffIncExcOff() {
        assertEquals(INC, Filters.nextTriState(null))
        assertEquals(EXC, Filters.nextTriState(INC))
        assertNull(Filters.nextTriState(EXC))
    }

    @Test
    fun setTagSetsAndRemovesWithoutTouchingTheInput() {
        val s = Filters.setTag(def, "Genre:Anime", EXC)
        assertEquals(EXC, s.tags["Genre:Anime"])
        assertFalse("Genre:Anime" in def.tags)
        val off = Filters.setTag(s, "Genre:Anime", null)
        assertFalse("Genre:Anime" in off.tags)
        assertEquals(def.tags, off.tags)
    }

    @Test
    fun normalizeDropsRelevanceWithoutText() {
        assertEquals("popular", Filters.normalizeState(def.copy(sort = "relevance")).sort)
        assertEquals("popular", Filters.normalizeState(def.copy(sort = "relevance", q = "   ")).sort)
        assertEquals("relevance", Filters.normalizeState(def.copy(sort = "relevance", q = "cat")).sort)
        assertEquals("top", Filters.normalizeState(def.copy(sort = "top")).sort)
    }

    @Test
    fun sanitizeNullGivesDefaults() {
        assertEquals(def, Filters.sanitizeState(null))
    }

    @Test
    fun sanitizeKeepsValidAndDropsInvalidFields() {
        val raw = RawFilterState(
            q = "x".repeat(250), sort = "bogus", days = "12", match = "weird",
            tags = mapOf("Genre:Anime" to "exc", "Type:Scene" to "inc", "bad" to "inc", "Genre:Cyberpunk" to "maybe", ":Empty" to "inc"),
        )
        val s = Filters.sanitizeState(raw)
        assertEquals(200, s.q.length)
        assertEquals("popular", s.sort)
        assertEquals("7", s.days)
        assertEquals("group", s.match)
        assertEquals(mapOf("Genre:Anime" to EXC, "Type:Scene" to INC), s.tags)
    }

    @Test
    fun sanitizeStartsFromEmptyTagsNotDefaults() {
        // core.js sanitizeState builds on emptyState(): a saved state with no tags has none.
        assertTrue(Filters.sanitizeState(RawFilterState(sort = "top")).tags.isEmpty())
        assertEquals("top", Filters.sanitizeState(RawFilterState(sort = "top")).sort)
        assertEquals("all", Filters.sanitizeState(RawFilterState(days = "all")).days)
        assertEquals("any", Filters.sanitizeState(RawFilterState(match = "any")).match)
    }

    @Test
    fun sanitizeWithGroupsDropsUnknownAndDisabledTags() {
        val raw = RawFilterState(
            tags = mapOf("Type:Application" to "inc", "Type:Web" to "exc", "Genre:NotATag" to "inc", "Resolution:Portrait 1080 x 1920" to "inc"),
        )
        val s = Filters.sanitizeState(raw, DEFAULT_GROUPS)
        assertEquals(mapOf("Type:Web" to EXC, "Resolution:Portrait 1080 x 1920" to INC), s.tags)
        // Without groups nothing is checked.
        assertEquals(4, Filters.sanitizeState(raw).tags.size)
    }

    @Test
    fun sanitizeAppliesNormalize() {
        assertEquals("popular", Filters.sanitizeState(RawFilterState(sort = "relevance")).sort)
        assertEquals("relevance", Filters.sanitizeState(RawFilterState(sort = "relevance", q = "cyberpunk")).sort)
    }

    @Test
    fun sanitizeKeepsPrevOnlyForQuickGroupsAndTheirOwnTags() {
        val raw = RawFilterState(
            tags = mapOf("Type:Scene" to "inc", "Type:Video" to "inc"),
            prev = mapOf(
                "Type" to mapOf("Type:Web" to "inc", "Genre:Anime" to "inc", "Type:Scene" to "nope"),
                "Genre" to mapOf("Genre:Anime" to "inc"),
                "Resolution" to mapOf("Resolution:Nope" to "inc"),
            ),
        )
        val s = Filters.sanitizeState(raw, DEFAULT_GROUPS)
        assertEquals(mapOf("Type" to mapOf("Type:Web" to INC)), s.prev)
        // Without groups the Resolution entry is kept (no tag list to check against).
        assertEquals(setOf("Type", "Resolution"), Filters.sanitizeState(raw).prev.keys)
    }

    @Test
    fun rawRoundTripKeepsTheState() {
        val s = def.copy(q = "neon", sort = "top", prev = mapOf("Resolution" to mapOf("Resolution:1920 x 1080" to INC)))
        assertEquals(s, Filters.sanitizeState(RawFilterState.of(s), DEFAULT_GROUPS))
    }

    @Test
    fun queryKeyOfTheDefaultState() {
        assertEquals(
            "sort=popular&days=7&inc=Age+Rating%3AEveryone&inc=Type%3AScene&inc=Type%3AVideo&per_page=30&cursor=*",
            Filters.queryKey(def),
        )
    }

    @Test
    fun buildSearchParamsRules() {
        val s = def.copy(q = "  three body ", sort = "top", match = "all")
            .let { Filters.setTag(it, "Genre:Anime", EXC) }
            .let { Filters.setTag(it, "Asset Genre:Anime", EXC) }
        assertEquals(
            "q=three+body&sort=top&inc=Age+Rating%3AEveryone&inc=Type%3AScene&inc=Type%3AVideo" +
                "&exc=Anime&match=all&per_page=30&cursor=abc%2B%3D",
            Filters.buildSearchParams(s, "abc+="),
        )
        // match is only sent with includes; days only for popular.
        val noInc = Filters.emptyState().copy(match = "any", sort = "recent")
        assertEquals("sort=recent&per_page=30&cursor=*", Filters.queryKey(noInc))
    }

    @Test
    fun queryKeyIgnoresTagOrderAndPrev() {
        val a = Filters.setTag(Filters.setTag(Filters.emptyState(), "Type:Video", INC), "Type:Scene", INC)
        val b = Filters.setTag(Filters.setTag(Filters.emptyState(), "Type:Scene", INC), "Type:Video", INC)
            .copy(prev = mapOf("Type" to mapOf("Type:Web" to INC)))
        assertEquals(Filters.queryKey(a), Filters.queryKey(b))
    }

    @Test
    fun countTagsAndDefaultSortAndSortLabel() {
        assertEquals(3, Filters.countTags(def))
        assertTrue(Filters.isDefaultSort(def))
        assertFalse(Filters.isDefaultSort(def.copy(days = "1")))
        assertEquals("Popular: This week", Filters.sortLabel(def))
        assertEquals("Popular: All time", Filters.sortLabel(def.copy(days = "all")))
        assertEquals("Top rated", Filters.sortLabel(def.copy(sort = "top")))
    }

    @Test
    fun toWorkshopQueryMapsSortDaysTagsAndMatch() {
        val q = Filters.toWorkshopQuery(Filters.setTag(def, "Genre:Anime", EXC).copy(q = "neon", days = "all"))
        assertEquals(WorkshopSort.POPULAR, q.sort)
        assertNull(q.days)
        assertEquals("neon", q.text)
        assertEquals(listOf(GroupTag("Age Rating", "Everyone"), GroupTag("Type", "Scene"), GroupTag("Type", "Video")), q.include)
        assertEquals(listOf("Anime"), q.exclude)
        assertEquals(MatchMode.GROUP, q.match)
        assertEquals(30, q.perPage)
        assertEquals(7, Filters.toWorkshopQuery(def).days)
        // all days = Top rated's query type, as steam_api.build_query does.
        assertEquals(0, Filters.toWorkshopQuery(def.copy(days = "all")).params().queryType)
    }

    // ---- quick toggles ----------------------------------------------------------------

    @Test
    fun portraitKeysAreTheRealPortraitTagsSorted() {
        assertEquals(
            listOf(
                "Resolution:Portrait 1080 x 1920", "Resolution:Portrait 1440 x 2560", "Resolution:Portrait 2160 x 3840",
                "Resolution:Portrait 720 x 1280", "Resolution:Portrait Standard Definition",
            ),
            QuickToggles.portraitKeys(DEFAULT_GROUPS),
        )
        assertTrue(QuickToggles.quickTarget(Quick.PORTRAIT, null).isEmpty())
        assertEquals(listOf("Type:Scene", "Type:Video"), QuickToggles.quickTarget(Quick.MOBILE, null))
    }

    @Test
    fun mobileIsOnForTheDefaultState() {
        assertTrue(QuickToggles.quickOn(def, Quick.MOBILE))
        assertFalse(QuickToggles.quickOn(def, Quick.PORTRAIT))
        // Not with another match mode, an extra Type tag, an excluded one, or only one of the two.
        assertFalse(QuickToggles.quickOn(def.copy(match = "all"), Quick.MOBILE))
        assertFalse(QuickToggles.quickOn(Filters.setTag(def, "Type:Web", INC), Quick.MOBILE))
        assertFalse(QuickToggles.quickOn(Filters.setTag(def, "Type:Web", EXC), Quick.MOBILE))
        assertFalse(QuickToggles.quickOn(Filters.setTag(def, "Type:Video", null), Quick.MOBILE))
        // Tags of other groups don't matter.
        assertTrue(QuickToggles.quickOn(Filters.setTag(def, "Genre:Anime", EXC), Quick.MOBILE))
    }

    @Test
    fun mobileOffClearsTheGroupWhenNothingWasRemembered() {
        val r = QuickToggles.toggleQuick(def, Quick.MOBILE)
        assertFalse(r.matchChanged)
        assertEquals(mapOf("Age Rating:Everyone" to INC), r.state.tags)
        assertTrue(r.state.prev.isEmpty())
        assertFalse(QuickToggles.quickOn(r.state, Quick.MOBILE))
    }

    @Test
    fun mobileOnRemembersAndOffRestores() {
        val start = Filters.setTag(Filters.setTag(Filters.emptyState(), "Type:Web", INC), "Genre:Anime", EXC)
        val on = QuickToggles.toggleQuick(start, Quick.MOBILE).state
        assertTrue(QuickToggles.quickOn(on, Quick.MOBILE))
        assertEquals(mapOf("Type:Web" to INC), on.prev["Type"])
        assertEquals(mapOf("Genre:Anime" to EXC, "Type:Scene" to INC, "Type:Video" to INC), on.tags)
        val off = QuickToggles.toggleQuick(on, Quick.MOBILE).state
        assertEquals(mapOf("Genre:Anime" to EXC, "Type:Web" to INC), off.tags)
        assertTrue(off.prev.isEmpty())
    }

    @Test
    fun offDoesNotRestoreARememberedTargetSet() {
        val weird = def.copy(prev = mapOf("Type" to mapOf("Type:Scene" to INC, "Type:Video" to INC)))
        val off = QuickToggles.toggleQuick(weird, Quick.MOBILE).state
        assertEquals(mapOf("Age Rating:Everyone" to INC), off.tags)
        assertTrue(off.prev.isEmpty())
    }

    @Test
    fun turningOnSwitchesMatchToGroup() {
        val any = Filters.setTag(Filters.emptyState(), "Type:Scene", INC).copy(match = "any")
        val r = QuickToggles.toggleQuick(any, Quick.MOBILE)
        assertTrue(r.matchChanged)
        assertEquals("group", r.state.match)
        assertEquals(mapOf("Type:Scene" to INC), r.state.prev["Type"])
    }

    @Test
    fun portraitTogglesTheResolutionGroupOnly() {
        val withRes = Filters.setTag(def, "Resolution:3840 x 2160", INC)
        val on = QuickToggles.toggleQuick(withRes, Quick.PORTRAIT).state
        assertTrue(QuickToggles.quickOn(on, Quick.PORTRAIT))
        assertTrue(QuickToggles.quickOn(on, Quick.MOBILE))
        assertEquals(5, Filters.groupMap(on, "Resolution").size)
        assertEquals(mapOf("Resolution:3840 x 2160" to INC), on.prev["Resolution"])
        val off = QuickToggles.toggleQuick(on, Quick.PORTRAIT).state
        assertEquals(withRes.tags, off.tags)
    }

    @Test
    fun toggleWithoutTargetsChangesNothing() {
        val r = QuickToggles.toggleQuick(def, Quick.PORTRAIT, groups = null)
        assertEquals(def, r.state)
        assertFalse(r.matchChanged)
    }

    @Test
    fun dropStalePrevForgetsAGroupThatChangedElsewhere() {
        val on = QuickToggles.toggleQuick(Filters.setTag(Filters.emptyState(), "Type:Web", INC), Quick.MOBILE).state
        // The user edits the Type group by hand: the remembered Web must not come back later.
        val edited = Filters.setTag(on, "Type:Video", null)
        assertTrue(QuickToggles.dropStalePrev(on, edited).prev.isEmpty())
        // An edit in another group keeps it.
        val other = Filters.setTag(on, "Genre:Anime", INC)
        assertEquals(on.prev, QuickToggles.dropStalePrev(on, other).prev)
    }

    @Test
    fun dropStalePrevKeepsAPrevJustSetByAToggle() {
        val before = Filters.setTag(Filters.emptyState(), "Type:Web", INC)
        val after = QuickToggles.toggleQuick(before, Quick.MOBILE).state
        assertEquals(after.prev, QuickToggles.dropStalePrev(before, after).prev)
    }

    // ---- sort menu ---------------------------------------------------------------------

    @Test
    fun sortMenuMergesSortAndDays() {
        val opts = SortMenu.options(hasQuery = false, currentSort = "popular")
        assertEquals(
            listOf(
                "Popular today", "Popular this week", "Popular, 3 months", "Popular, 6 months", "Popular this year",
                "Popular, all time", "Most recent", "Most subscribed", "Top rated", "Last updated",
            ),
            opts.map { it.label },
        )
        assertEquals("popular:7", SortMenu.value(def))
        assertEquals("Popular this week", SortMenu.label(def))
        assertTrue(SortMenu.options(hasQuery = true, currentSort = "popular").any { it.value == "relevance" })
        // Best match stays listed while it is the current sort.
        assertTrue(SortMenu.options(hasQuery = false, currentSort = "relevance").any { it.value == "relevance" })
    }

    @Test
    fun sortMenuApply() {
        assertEquals(def.copy(days = "90"), SortMenu.apply(def, "popular:90"))
        val top = SortMenu.apply(def, "top")
        assertEquals("top", top.sort)
        assertEquals("7", top.days)
        assertEquals("Top rated", SortMenu.label(top))
    }
}
