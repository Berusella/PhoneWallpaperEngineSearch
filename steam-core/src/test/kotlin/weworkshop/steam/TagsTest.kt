package weworkshop.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagsTest {
    @Test
    fun groupsKeepTagsPyOrderAndSizes() {
        assertEquals(
            listOf("Type", "Age Rating", "Genre", "Resolution", "Category", "Asset Type", "Asset Genre", "Script Type", "Miscellaneous"),
            WorkshopTags.GROUPS.keys.toList(),
        )
        val sizes = WorkshopTags.GROUPS.mapValues { it.value.size }
        assertEquals(
            mapOf(
                "Type" to 4, "Age Rating" to 3, "Genre" to 25, "Resolution" to 26, "Category" to 3,
                "Asset Type" to 9, "Asset Genre" to 19, "Script Type" to 5, "Miscellaneous" to 12,
            ),
            sizes,
        )
        WorkshopTags.GROUPS.forEach { (g, tags) -> assertEquals(g, tags.size, tags.map { it.name }.toSet().size) }
    }

    @Test
    fun referenceTotalsMatchTheNotes() {
        assertEquals(1733144, WorkshopTags.find("Type", "Scene")!!.total)
        assertEquals(380106, WorkshopTags.find("Age Rating", "Mature")!!.total)
        assertEquals(21156, WorkshopTags.find("resolution", "portrait 1080 x 1920")!!.total)
        assertNull(WorkshopTags.find("Type", "Horror"))
    }

    @Test
    fun applicationIsDisabledAndSharedTagsPointAtGenre() {
        assertTrue(WorkshopTags.find("Type", "Application")!!.disabled)
        val shared = WorkshopTags.GROUPS.getValue("Asset Genre").filter { it.sharedWith != null }.map { it.name }
        assertEquals(listOf("Unspecified", "Abstract", "Anime", "Nature", "CGI", "Technology", "Vehicle", "Memes", "Sports"), shared)
        val genre = WorkshopTags.GROUPS.getValue("Genre").map { it.name }.toSet()
        assertTrue(shared.all { it in genre })
        // A shared tag carries the same total in both groups: it is the same tag in the API.
        assertEquals(WorkshopTags.find("Genre", "Anime")!!.total, WorkshopTags.find("Asset Genre", "Anime")!!.total)
    }

    @Test
    fun lowercaseLookups() {
        assertEquals(mapOf("scene" to "Scene", "video" to "Video", "web" to "Web", "application" to "Application"), WorkshopTags.TYPE_TAGS)
        assertEquals(setOf("everyone", "questionable", "mature"), WorkshopTags.AGE_TAGS.keys)
        assertEquals("Preset", WorkshopTags.CATEGORY_TAGS["preset"])
    }
}
