package weworkshop.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** The one rule for an item's files: top-level dot entries are the folder's, everything else regular is the item's. */
class ItemContentTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun item(): File {
        val d = tmp.newFolder("item")
        for (n in listOf("video.mp4", "project.json", "materials/.keep", "materials/deep/a.tex", ".we-browser.json", ".DepotDownloader/depot.config", ".DepotDownloader.old/x", ".tmp.1.json")) {
            File(d, n).apply { parentFile.mkdirs() }.writeText(n)
        }
        return d
    }

    @Test
    fun topLevelDotEntriesAreTheFolders() {
        val d = item()
        val names = ItemContent.files(d).map { it.relativeTo(d).path }.sorted()
        assertEquals(listOf("materials/.keep", "materials/deep/a.tex", "project.json", "video.mp4"), names)
        assertTrue(ItemContent.isFolderEntry(".we-browser.json"))
        assertFalse(ItemContent.isFolderEntry("project.json"))
    }

    @Test
    fun symlinksInsideAreNeitherFollowedNorCounted() {
        val d = item()
        val outside = tmp.newFolder("outside").also { File(it, "secret.bin").writeText("x") }
        Files.createSymbolicLink(File(d, "linked-dir").toPath(), outside.toPath())
        Files.createSymbolicLink(File(d, "linked.bin").toPath(), File(outside, "secret.bin").toPath())
        val names = ItemContent.files(d).map { it.name }
        assertFalse(names.contains("secret.bin"))
        assertFalse(names.contains("linked.bin"))
        // The folder itself may be reached through a link (a CLI output path).
        val via = File(tmp.root, "via").toPath()
        Files.createSymbolicLink(via, d.toPath())
        assertEquals(4, ItemContent.files(via.toFile()).size)
    }

    @Test
    fun missingFolderHasNoFiles() {
        assertTrue(ItemContent.files(File(tmp.root, "nope")).isEmpty())
    }
}
