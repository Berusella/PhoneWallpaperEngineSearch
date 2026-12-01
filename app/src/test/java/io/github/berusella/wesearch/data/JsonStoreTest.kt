package io.github.berusella.wesearch.data

import io.github.berusella.wesearch.logic.RawFilterState
import io.github.berusella.wesearch.steam.CachedItem
import io.github.berusella.wesearch.steam.CachedResults
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JsonStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Serializable
    data class Sample(val name: String, val n: Int = 0, val list: List<String> = emptyList())

    @Test
    fun missingFileReadsAsNull() {
        val store = JsonStore(File(tmp.root, "none.json"), Sample.serializer())
        assertNull(store.read())
    }

    @Test
    fun roundTripAndOverwrite() {
        val f = File(tmp.root, "sub/a.json")
        val store = JsonStore(f, Sample.serializer())
        store.write(Sample("one", 1, listOf("x")))
        assertEquals(Sample("one", 1, listOf("x")), store.read())
        store.write(Sample("two"))
        assertEquals(Sample("two"), JsonStore(f, Sample.serializer()).read())
        assertFalse(File(f.path + ".new").exists())
    }

    @Test
    fun corruptFileIsMovedAsideAndReadsAsNull() {
        val f = File(tmp.root, "bad.json")
        f.writeText("{\"name\": \"trunc")
        val lines = mutableListOf<String>()
        val store = JsonStore(f, Sample.serializer()) { lines += it }
        assertNull(store.read())
        assertFalse(f.exists())
        assertTrue(File(f.path + ".corrupt").exists())
        assertEquals(1, lines.size)
        // The next write works normally.
        store.write(Sample("fresh"))
        assertEquals(Sample("fresh"), store.read())
    }

    /** Review 1, B-L12: a second bad file doesn't replace the first one moved aside. */
    @Test
    fun aSecondCorruptFileKeepsTheFirst() {
        val f = File(tmp.root, "fav.json")
        val store = JsonStore(f, Sample.serializer())
        f.writeText("first bad")
        assertNull(store.read())
        f.writeText("second bad")
        assertNull(store.read())
        assertEquals("first bad", File(f.path + ".corrupt").readText())
        assertEquals("second bad", File(f.path + ".corrupt.2").readText())
        f.writeText("third bad")
        assertNull(store.read())
        f.writeText("fourth bad")
        assertNull(store.read())
        assertEquals("first bad", File(f.path + ".corrupt").readText())
        assertEquals("fourth bad", File(f.path + ".corrupt.3").readText())
    }

    @Test
    fun wrongShapeIsTreatedAsCorrupt() {
        val f = File(tmp.root, "shape.json")
        f.writeText("[1, 2, 3]")
        assertNull(JsonStore(f, Sample.serializer()).read())
        assertTrue(File(f.path + ".corrupt").exists())
    }

    @Test
    fun unknownKeysAndNumbersAsStringsAreAccepted() {
        val f = File(tmp.root, "old.json")
        f.writeText("""{"name": "x", "extra": true, "n": 3}""")
        assertEquals(Sample("x", 3), JsonStore(f, Sample.serializer()).read())
        // A saved filter from the web app may carry days as a number.
        val g = File(tmp.root, "filter.json")
        g.writeText("""{"q": "a", "days": 7, "tags": {"Type:Scene": "inc"}}""")
        assertEquals(RawFilterState(q = "a", days = "7", tags = mapOf("Type:Scene" to "inc")), JsonStore(g, RawFilterState.serializer()).read())
    }

    @Test
    fun cachedResultsRoundTrip() {
        val f = File(tmp.root, "results-cache.json")
        val store = JsonStore(f, CachedResults.serializer())
        val r = CachedResults(
            key = "sort=popular", savedAt = 123, total = 99, cursor = "AoJ=", hasMore = true, firstVisible = 4,
            filter = RawFilterState(q = "", sort = "popular", days = "7", tags = mapOf("Type:Scene" to "inc")),
            items = listOf(CachedItem(1, "【CJK】タイトル", "https://images.steamusercontent.com/ugc/1/", "Scene", score = 0.9f, votesUp = 10, tags = listOf("Anime"))),
        )
        store.write(r)
        assertEquals(r, store.read())
        assertEquals("【CJK】タイトル", store.read()!!.items[0].toItem().title)
    }
}
