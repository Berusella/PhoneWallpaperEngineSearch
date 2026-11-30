package io.github.berusella.wesearch.data

import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.Preset
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.RawFilterState
import io.github.berusella.wesearch.logic.TagValue.EXC
import io.github.berusella.wesearch.logic.TagValue.INC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** filters.json, presets.json and settings.json: round trips, old shapes, bad data. */
class BrowseStoresTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val def = Filters.DEFAULT_STATE
    private fun file(name: String, text: String? = null) = File(tmp.root, name).also { if (text != null) it.writeText(text) }

    // ---- filters.json ----------------------------------------------------------------------

    @Test
    fun filtersRoundTripKeepsEverythingIncludingPrev() {
        val f = file("filters.json")
        val store = FilterStore(f)
        assertNull(store.load())
        val s = QuickToggles.toggleQuick(
            Filters.setTag(def.copy(q = "neon", sort = "relevance", match = "group"), "Genre:Anime", EXC),
            QuickToggles.Quick.PORTRAIT,
        ).state
        store.save(s)
        assertEquals(s, FilterStore(f).load())
        assertTrue(f.readText().contains("\"v\":1"))
    }

    @Test
    fun versionedFileIsNotMigrated() {
        // A user who really wants only Video + Everyone keeps it.
        val f = file("filters.json", """{"v":1,"state":{"tags":{"Type:Video":"inc","Age Rating:Everyone":"inc"}}}""")
        assertEquals(mapOf("Type:Video" to INC, "Age Rating:Everyone" to INC), FilterStore(f).load()!!.tags)
    }

    @Test
    fun bareOldShapeIsAcceptedAndMigratedOnce() {
        // The web app's we.filters.v1 shape, days as a number, the old default tags.
        val f = file("filters.json", """{"q":"rain","sort":"top","days":7,"match":"any","tags":{"Type:Video":"inc","Age Rating:Everyone":"inc"}}""")
        val s = FilterStore(f).load()!!
        assertEquals(def.tags, s.tags)
        assertEquals("rain", s.q)
        assertEquals("top", s.sort)
        assertEquals("any", s.match)
        // Any other bare state is taken as it is.
        file("filters.json", """{"tags":{"Type:Video":"inc"}}""")
        assertEquals(mapOf("Type:Video" to INC), FilterStore(f).load()!!.tags)
    }

    @Test
    fun unknownTagsAndValuesAreDropped() {
        val f = file(
            "filters.json",
            """{"v":1,"state":{"sort":"weird","days":"3","match":"most","q":"${"x".repeat(250)}",
               "tags":{"Genre:Anime":"exc","Genre:NotATag":"inc","Type:Application":"inc","Resolution:Portrait 1080 x 1920":"maybe","NoGroup":"inc"},
               "prev":{"Type":{"Type:Web":"inc","Genre:Anime":"inc"},"Genre":{"Genre:Anime":"inc"}}}}""",
        )
        val s = FilterStore(f).load()!!
        assertEquals(mapOf("Genre:Anime" to EXC), s.tags)
        assertEquals("popular", s.sort)
        assertEquals("7", s.days)
        assertEquals("group", s.match)
        assertEquals(200, s.q.length)
        assertEquals(mapOf("Type" to mapOf("Type:Web" to INC)), s.prev)
    }

    @Test
    fun corruptOrWrongShapeFallsBackToNothing() {
        val f = file("filters.json", """{"v":1,"state":{"tags":""")
        val lines = mutableListOf<String>()
        assertNull(FilterStore(f) { lines += it }.load())
        assertFalse(f.exists())
        assertTrue(File(f.path + ".corrupt").exists())
        file("filters.json", "[1,2]")
        assertNull(FilterStore(f).load())
        // A wrong type inside is either refused or read as "no tags"; never a crash.
        file("filters.json", """{"v":1,"state":{"tags":5}}""")
        assertTrue(FilterStore(f) { lines += it }.load()?.tags.isNullOrEmpty())
        assertTrue(lines.isNotEmpty())
        // The next save works normally.
        FilterStore(f).save(def)
        assertEquals(def, FilterStore(f).load())
    }

    @Test
    fun legacyFilterFromTheResultsCacheIsSanitizedAndMigrated() {
        val store = FilterStore(file("filters.json"))
        assertNull(store.fromLegacy(null))
        val old = RawFilterState(q = "x", tags = mapOf("Type:Video" to "inc", "Age Rating:Everyone" to "inc"))
        assertEquals(def.tags, store.fromLegacy(old)!!.tags)
        val custom = RawFilterState(tags = mapOf("Genre:Anime" to "inc", "Genre:Gone" to "inc"))
        assertEquals(mapOf("Genre:Anime" to INC), store.fromLegacy(custom)!!.tags)
    }

    // ---- presets.json ----------------------------------------------------------------------

    @Test
    fun presetsRoundTripAsTheWebAppsArray() {
        val f = file("presets.json")
        val store = PresetStore(f)
        assertEquals(emptyList<Preset>(), store.load())
        val list = listOf(Preset("lk3", "Phone", Filters.setTag(def, "Genre:Anime", EXC)), Preset("lk4", "All", Filters.emptyState()))
        store.save(list)
        assertTrue(f.readText().startsWith("["))
        assertEquals(list, PresetStore(f).load())
    }

    @Test
    fun presetsToleratesObjectsNumbersAndBrokenEntries() {
        val f = file(
            "presets.json",
            """{"presets":[{"id":12,"name":"Num","state":{"tags":{"Genre:Anime":"inc"}}},
                 {"id":"b","name":5},{"id":"c","name":["x"]},"junk",
                 {"id":"d","name":"Gone tags","state":{"tags":{"Genre:Nope":"inc"}}}]}""",
        )
        val lines = mutableListOf<String>()
        val out = PresetStore(f) { lines += it }.load()
        assertEquals(listOf("12" to "Num", "b" to "5", "d" to "Gone tags"), out.map { it.id to it.name })
        assertEquals(mapOf("Genre:Anime" to INC), out[0].state.tags)
        assertTrue(out[2].state.tags.isEmpty())
        assertTrue(lines.any { it.contains("skipped") })
        file("presets.json", "not json")
        assertEquals(emptyList<Preset>(), PresetStore(f).load())
    }

    // ---- the size limit (maxSizeMb) -----------------------------------------------------------

    @Test
    fun sizeLimitRoundTripsAndOldFilesMeanAny() {
        val f = file("filters.json")
        FilterStore(f).save(def.copy(maxSizeMb = 2.5))
        assertTrue(f.readText().contains("\"maxSizeMb\":2.5"))
        assertEquals(2.5, FilterStore(f).load()!!.maxSizeMb)
        // A whole number written by hand (or by an older build) reads too.
        file("filters.json", """{"v":1,"state":{"maxSizeMb":5}}""")
        assertEquals(5.0, FilterStore(f).load()!!.maxSizeMb)
        // No limit is not written at all, so the file keeps the web app's shape.
        FilterStore(f).save(def)
        assertFalse(f.readText().contains("maxSizeMb"))
        // Files from before the size filter (versioned or the web app's bare shape): no limit.
        file("filters.json", """{"v":1,"state":{"tags":{"Genre:Anime":"exc"}}}""")
        assertNull(FilterStore(f).load()!!.maxSizeMb)
        file("filters.json", """{"q":"rain","tags":{"Type:Video":"inc"}}""")
        assertNull(FilterStore(f).load()!!.maxSizeMb)
        // Out of range: no limit, the rest of the filter stays.
        file("filters.json", """{"v":1,"state":{"q":"x","maxSizeMb":0}}""")
        assertEquals("x", FilterStore(f).load()!!.q)
        assertNull(FilterStore(f).load()!!.maxSizeMb)
        file("filters.json", """{"v":1,"state":{"maxSizeMb":-5}}""")
        assertNull(FilterStore(f).load()!!.maxSizeMb)
    }

    @Test
    fun presetsKeepTheSizeLimitAndTheWebAppsPresetsStillLoad() {
        val f = file("presets.json")
        val list = listOf(
            Preset("a", "Small phone", Filters.setTag(def, "Genre:Anime", EXC).copy(maxSizeMb = 5.0)),
            Preset("b", "Half a megabyte", def.copy(maxSizeMb = 0.5)),
            Preset("c", "No limit", def),
        )
        PresetStore(f).save(list)
        assertTrue(f.readText().startsWith("["))
        assertEquals(list, PresetStore(f).load())
        // The web app's array (no maxSizeMb anywhere) loads without a limit.
        file("presets.json", """[{"id":"w1","name":"Web","state":{"q":"","sort":"top","days":"7","match":"group","tags":{"Genre:Anime":"inc"},"prev":{}}}]""")
        val web = PresetStore(f).load()
        assertEquals(listOf("Web"), web.map { it.name })
        assertNull(web[0].state.maxSizeMb)
    }

    // ---- settings.json ---------------------------------------------------------------------

    @Test
    fun layoutAndSwitchPersist() {
        val f = file("settings.json")
        val store = SettingsStore(f)
        assertEquals(AppSettings.migrate(AppSettings()), store.load())
        assertEquals(BrowseLayout.G3, store.load().browseLayout)
        store.save(AppSettings(layout = BrowseLayout.LIST.wire, showWebApp = true))
        val back = SettingsStore(f).load()
        assertEquals(BrowseLayout.LIST, back.browseLayout)
        assertTrue(back.showWebApp)
    }

    @Test
    fun unknownLayoutOrCorruptSettingsGiveTheDefaults() {
        val f = file("settings.json", """{"layout":"g9","extra":1}""")
        assertEquals(BrowseLayout.G3, SettingsStore(f).load().browseLayout)
        assertEquals("g3", SettingsStore(f).load().layout)
        file("settings.json", "{")
        assertEquals(AppSettings.migrate(AppSettings()), SettingsStore(f).load())
        assertEquals(BrowseLayout.G2, BrowseLayout.of("g2"))
        assertEquals(BrowseLayout.G3, BrowseLayout.of(null))
    }

    @Test
    fun storesInOneFolder() {
        val s = BrowseStores.inDir(tmp.root)
        s.settings.save(AppSettings(layout = "g2"))
        s.filters.save(def)
        s.presets.save(emptyList())
        assertTrue(File(tmp.root, "settings.json").exists())
        assertTrue(File(tmp.root, "filters.json").exists())
        assertTrue(File(tmp.root, "presets.json").exists())
    }
}
