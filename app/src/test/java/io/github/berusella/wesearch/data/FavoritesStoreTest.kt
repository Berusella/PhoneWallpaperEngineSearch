package io.github.berusella.wesearch.data

import io.github.berusella.wesearch.logic.Favorites
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import weworkshop.steam.WorkshopItem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class FavoritesStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000L

    /** Writes and exports run at once (Unconfined), so the file is there when the call returns. */
    private fun store(file: File = File(tmp.root, "favorites.json")) =
        FavoritesStore(file, CoroutineScope(Dispatchers.Unconfined), clock = { now }, io = Dispatchers.Unconfined)

    private fun item(id: Long) = WorkshopItem(
        id = id, title = "Item $id", previewUrl = "https://images.steamusercontent.com/ugc/$id/", type = "Video", ageRating = "Everyone",
        category = "Wallpaper", tags = listOf("Video"), fileSize = 1_000, subscriptions = 10, lifetimeSubscriptions = 10, favorited = 0,
        views = 0, score = null, votesUp = null, votesDown = null, timeCreated = 0, timeUpdated = 0, creatorId = 0, creatorName = null,
        shortDescription = "",
    )

    @Test
    fun heartsToggleOneListThatSurvivesARestart() {
        val f = File(tmp.root, "favorites.json")
        val s = store(f)
        assertTrue(s.toggle(item(1)))
        now = 2_000
        assertTrue(s.toggle(item(2)))
        now = 3_000
        assertTrue(s.toggle(item(3)))
        assertFalse(s.toggle(item(2)))
        assertEquals(listOf("3", "1"), s.list.value.map { it.id })
        assertTrue(f.readText().contains("\"app\":\"we-browser\""))
        val again = store(f)
        again.load()
        assertEquals(listOf("3", "1"), again.list.value.map { it.id })
        assertTrue(again.isFavorite(1))
    }

    @Test
    fun removeGivesTheSnapshotForUndo() {
        val s = store()
        s.add(item(1))
        now = 2_000
        s.add(item(2))
        val snap = s.remove(1)
        assertNotNull(snap)
        assertNull(s.remove(1))
        s.restore(snap!!)
        assertEquals(listOf("2", "1"), s.list.value.map { it.id })
    }

    @Test
    fun importReportsAddedPresentAndSkipped() {
        val s = store()
        s.add(item(3900000002))
        val msg = s.importText(
            """{"app":"we-browser","version":1,"favorites":[{"id":"3900000001","title":"A","added_at":5},""" +
                """{"id":"3900000002"},{"id":"nope"},{"title":"no id"}]}""",
        )
        assertEquals("1 added, 1 already present, 2 skipped.", msg)
        assertEquals(2, s.list.value.size)
        assertEquals("That file is not valid JSON.", s.importText("{not json"))
        assertEquals("This file is not a favorites export.", s.importText("""{"presets":[]}"""))
    }

    @Test
    fun importFromAStreamIsCappedInSize() {
        val s = store()
        val big = ByteArray(Favorites.MAX_IMPORT_BYTES + 1) { ' '.code.toByte() }
        s.importFrom { ByteArrayInputStream(big) }
        assertEquals("That file is too large to be a favorites export.", s.message.value)
        s.importFrom { ByteArrayInputStream("""[{"id":"7"}]""".toByteArray()) }
        assertEquals("1 added, 0 already present, 0 skipped.", s.message.value)
        s.importFrom { null }
        assertTrue(s.message.value!!.startsWith("Import failed"))
    }

    @Test
    fun exportWritesTheWebFormatThatImportsAgain() {
        val s = store()
        s.add(item(5))
        val out = ByteArrayOutputStream()
        s.exportTo { out }
        assertEquals("Exported 1 favorite.", s.message.value)
        val other = store(File(tmp.root, "other.json"))
        assertEquals("1 added, 0 already present, 0 skipped.", other.importText(out.toString(Charsets.UTF_8.name())))
        assertEquals(s.list.value, other.list.value)
    }

    @Test
    fun aBrokenFileStartsEmpty() {
        val f = File(tmp.root, "favorites.json")
        f.writeText("{broken")
        val s = store(f)
        s.load()
        assertTrue(s.list.value.isEmpty())
        val bare = File(tmp.root, "bare.json")
        bare.writeText("""[{"id":"9","title":"bare array"}]""")
        val b = store(bare)
        b.load()
        assertEquals("bare array", b.list.value.single().title)
    }

    /** Review 1, B-M1 / D-L1: a file saved by an older version with "07" next to "7" is cleaned on load and written back. */
    @Test
    fun paddedAndRepeatedIdsAreCleanedAndSavedOnLoad() {
        val f = File(tmp.root, "favorites.json")
        f.writeText("""{"app":"we-browser","version":1,"favorites":[{"id":"7","title":"a"},{"id":"07","title":"b"},{"id":"0","title":"zero"},{"id":"008","title":"c"}]}""")
        val s = store(f)
        s.load()
        assertEquals(listOf("7", "8"), s.list.value.map { it.id })
        assertEquals(listOf(7L, 8L), s.list.value.map { it.itemId })
        assertTrue(s.isFavorite(8))
        val again = store(f)
        again.load()
        assertEquals(listOf("7", "8"), again.list.value.map { it.id })
        assertFalse(f.readText().contains("\"07\""))
    }

    @Test
    fun aCleanFileIsNotRewrittenOnLoad() {
        val f = File(tmp.root, "favorites.json")
        f.writeText("""{"app":"we-browser","version":1,"favorites":[{"id":"7","title":"a"}]}""")
        val before = f.readText()
        store(f).load()
        assertEquals(before, f.readText())
    }
}
