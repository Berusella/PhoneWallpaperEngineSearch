package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * One item folder through its interface, on real temp folders: opening by id, the marker
 * (byte for byte what we-browser's downloads.py writes, and what it reads back), finishing a
 * download, reading, deleting.
 */
class ItemFolderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val root: File by lazy { tmp.newFolder("WE-Workshop") }

    private fun open(id: Long) = ItemFolder.open(root, id)!!

    private fun marker(id: Long) = File(root, "$id/${ItemFolder.MARKER}").readText()

    private fun files(id: Long, vararg files: Pair<String, Int>): File {
        val d = File(root, id.toString()).apply { mkdirs() }
        for ((n, size) in files) File(d, n).apply { parentFile.mkdirs() }.writeBytes(ByteArray(size))
        return d
    }

    // ---- open ------------------------------------------------------------------------------

    @Test
    fun opensDirectChildrenOfTheResolvedRootOnly() {
        val f = open(123)
        assertEquals(File(root.canonicalFile, "123"), f.dir)
        assertFalse(f.exists())
        assertEquals(0L, f.bytesOnDisk())
        assertNull(f.read())
        assertNull(ItemFolder.open(root, 0))
        assertNull(ItemFolder.open(root, -1))
        // A symlink in place of the folder is refused.
        val outside = tmp.newFolder("victim")
        Files.createSymbolicLink(File(root, "77").toPath(), outside.toPath())
        assertNull(ItemFolder.open(root, 77))
    }

    // ---- the marker ------------------------------------------------------------------------

    @Test
    fun beginWritesTheIncompleteMarkerByteForByteWhatPythonWrites() {
        val f = open(3_900_000_001)
        f.begin(1_764_460_800_123)
        assertTrue(f.exists())
        assertEquals("{\n \"id\": \"3900000001\",\n \"state\": \"incomplete\",\n \"started_at\": 1764460800.123\n}", marker(3_900_000_001))
        // No temp files left behind.
        assertEquals(listOf(ItemFolder.MARKER), f.dir.list()!!.toList())
        assertEquals(LibraryEntry.State.INCOMPLETE, f.read()!!.state)
    }

    @Test
    fun secondsLikePythonFloats() {
        val f = open(5)
        for ((ms, text) in listOf(1_764_460_800_000 to "1764460800.0", 1_764_460_800_120 to "1764460800.12", 1_764_460_800_005 to "1764460800.005")) {
            f.begin(ms)
            assertTrue(marker(5), marker(5).contains("\"started_at\": $text\n"))
        }
    }

    @Test
    fun finishWritesTheCompleteMarkerByteForByteWhatPythonWrites() {
        // json.dump escapes non-ASCII (ensure_ascii) and quotes; None -> null, False -> false.
        val project = """{"title": "Project title", "type": "scene", "file": "scene.json"}"""
        val d = files(3_900_000_001, "scene.pkg" to 18_000)
        File(d, "project.json").writeText(project)
        val r = open(3_900_000_001).finish("夜の桜 \"Night\"", 1_764_460_805_007)
        val size = 18_000 + project.length
        val expected = "{\n \"id\": \"3900000001\",\n \"title\": \"\\u591c\\u306e\\u685c \\\"Night\\\"\",\n \"state\": \"complete\",\n" +
            " \"completed_at\": 1764460805.007,\n \"video\": \"scene.pkg\",\n \"preview\": null,\n \"size\": $size,\n" +
            " \"type\": \"Scene\",\n \"already_present\": false\n}"
        assertEquals(expected, marker(3_900_000_001))
        r as ItemFolder.Finish.Complete
        assertEquals("scene.pkg", r.mainFile)
        assertEquals(size.toLong(), r.bytes)
        assertNull(r.phoneNote)
        assertEquals(setOf("project.json", "scene.pkg", ItemFolder.MARKER), d.list()!!.toSet())
    }

    @Test
    fun finishAfterBeginReadsBackCompleteWithProjectTitleWhenTheJobHasNone() {
        val d = files(6, "clip.mp4" to 1234, "preview.gif" to 10)
        File(d, "project.json").writeText("""{"title": "From project", "type": "video", "file": "clip.mp4", "preview": "preview.gif"}""")
        val f = open(6)
        f.begin(1_000_500)
        val r = f.finish(" ", 1_764_460_805_007)
        assertTrue(r is ItemFolder.Finish.Complete)
        val text = marker(6)
        assertTrue(text, text.contains("\"title\": \"From project\",\n"))
        assertTrue(text, text.contains("\"video\": \"clip.mp4\",\n \"preview\": \"preview.gif\",\n"))
        assertTrue(text, text.contains("\"type\": \"Video\",\n"))
        val e = f.read()!!
        assertEquals(LibraryEntry.State.COMPLETE, e.state)
        assertEquals("From project", e.title)
        assertEquals(1_764_460_805_007L, e.completedAt)
        assertEquals("clip.mp4", e.mainFile)
        assertFalse(e.sceneProject)
        // Only the marker in the folder's own entries: no temp files.
        assertEquals(setOf("clip.mp4", "preview.gif", "project.json", ItemFolder.MARKER), d.list()!!.toSet())
    }

    @Test
    fun finishWithoutAWallpaperFileLeavesTheIncompleteMarker() {
        val d = files(7, "preview.jpg" to 20, "materials/a.tex" to 70)
        File(d, "project.json").writeText("""{"title": "Broken scene", "type": "scene", "file": "scene.json"}""")
        val f = open(7)
        f.begin(1_000)
        assertEquals(ItemFolder.Finish.NoMainFile, f.finish("T", 2_000))
        assertTrue(marker(7).contains("\"state\": \"incomplete\""))
        // project.json alone is not a wallpaper file either.
        val g = files(8)
        File(g, "project.json").writeText("""{"title": "Only project", "file": "project.json"}""")
        assertEquals(ItemFolder.Finish.NoMainFile, open(8).finish("T", 2_000))
    }

    @Test
    fun finishFallsBackToTheLargestFileAndNotesTheType() {
        files(9, "preview.png" to 5000, "big.html" to 300, "small.txt" to 3)
        File(root, "9/project.json").writeText("""{"title": "Web", "type": "web"}""")
        val r = open(9).finish("Web thing", 2_000) as ItemFolder.Finish.Complete
        assertEquals("big.html", r.mainFile)
        assertTrue(r.phoneNote!!.startsWith("Web wallpapers"))
        assertTrue(marker(9).contains("\"type\": \"Web\",\n"))
    }

    @Test
    fun finishReportsTheItemsFilesForTheMediaScan() {
        val d = files(
            10,
            "clip.mp4" to 10, "materials/.keep" to 0, "materials/a.tex" to 5,
            ".DepotDownloader/depot.config" to 4, ".DepotDownloader.old/depot.config" to 4, ".tmp.x.json" to 1,
        )
        File(d, "project.json").writeText("""{"type": "video", "file": "clip.mp4"}""")
        val outside = tmp.newFile("outside.bin")
        Files.createSymbolicLink(File(d, "link.bin").toPath(), outside.toPath())
        val f = open(10)
        f.begin(1_000)
        val r = f.finish("T", 2_000) as ItemFolder.Finish.Complete
        val names = r.files.map { it.relativeTo(d).path }.sorted()
        assertEquals(listOf("clip.mp4", "materials/.keep", "materials/a.tex", "project.json"), names)
    }

    /** A dot file at the top is the folder's, never the item's main file (the one files rule, ItemContent). */
    @Test
    fun hiddenTopLevelFilesAreNeverTheMainFile() {
        files(11, ".nomedia" to 9000, "real.mp4" to 100)
        File(root, "11/project.json").writeText("""{"title": "x"}""")
        val e = open(11).read()!!
        assertEquals("real.mp4", e.mainFile)
        assertTrue(e.mainGuessed)
    }

    @Test
    fun finishReportsAMarkerThatCannotBeWritten() {
        val d = files(12, "clip.mp4" to 10)
        File(d, "project.json").writeText("""{"type": "video", "file": "clip.mp4"}""")
        d.setWritable(false)
        try {
            assumeTrue("needs a folder this user can't write to", !d.canWrite())
            assertEquals(ItemFolder.Finish.MarkerNotWritten, open(12).finish("T", 2_000))
        } finally {
            d.setWritable(true)
        }
    }

    @Test
    fun readsTheWebAppsMarkers() {
        // The key set and value types of the markers in the phone's Download/WE-Workshop (values invented).
        val d = files(3_900_000_304, "scene.pkg" to 10)
        File(d, ItemFolder.MARKER).writeText(
            "{\n \"id\": \"3900000304\",\n \"title\": \"Some scene\",\n \"state\": \"complete\",\n \"completed_at\": 1764000000.5,\n" +
                " \"video\": \"scene.pkg\",\n \"preview\": \"preview.jpg\",\n \"size\": 18500000,\n \"type\": \"Scene\",\n \"already_present\": false\n}",
        )
        val e = open(3_900_000_304).read()!!
        assertEquals(LibraryEntry.State.COMPLETE, e.state)
        assertEquals("Some scene", e.title)
        assertEquals("Scene", e.type)
        assertEquals(1_764_000_000_500L, e.completedAt)
        assertEquals("scene.pkg", e.mainFile)
        // An integer time works too.
        File(d, ItemFolder.MARKER).writeText("""{"id": "1", "state": "complete", "completed_at": 1764000000, "video": "scene.pkg"}""")
        assertEquals(1_764_000_000_000L, open(3_900_000_304).read()!!.completedAt)
    }

    @Test
    fun ignoresSymlinkedAndHugeMarkers() {
        val real = tmp.newFile("real.json").apply { writeText("""{"state": "complete", "title": "Linked", "video": "a.mp4"}""") }
        val d = files(13, "a.mp4" to 1)
        Files.createSymbolicLink(File(d, ItemFolder.MARKER).toPath(), real.toPath())
        val e = open(13).read()!!
        assertEquals(LibraryEntry.State.INCOMPLETE, e.state) // no project.json, no usable marker
        assertEquals("", e.title)
        val g = files(14, "a.mp4" to 1)
        File(g, ItemFolder.MARKER).writeText("{\"state\": \"complete\", \"video\": \"a.mp4\", \"pad\": \"" + "x".repeat(2_100_000) + "\"}")
        assertEquals(LibraryEntry.State.INCOMPLETE, open(14).read()!!.state)
        // Writing over a symlinked marker replaces the link, never the file it points to.
        open(13).begin(1_000)
        assertFalse(Files.isSymbolicLink(File(d, ItemFolder.MARKER).toPath()))
        assertTrue(real.readText().contains("Linked"))
    }

    @Test
    fun aJobRecordWithoutAMarkerMeansIncomplete() {
        files(15, "j.mp4" to 10)
        File(root, "15/project.json").writeText("""{"title": "Job", "type": "video", "file": "j.mp4"}""")
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, open(15).read()!!.state)
        assertEquals(LibraryEntry.State.INCOMPLETE, open(15).read(Job(id = 15, title = "From the job", state = JobState.FAILED))!!.state)
        assertNotNull(open(15).read()!!.completedAt)
    }

    // ---- delete ----------------------------------------------------------------------------

    @Test
    fun deleteRemovesTheWholeFolderWithBookkeeping() {
        val d = files(40, "g.mp4" to 10, "sub/deep.bin" to 3, ".DepotDownloader/depot.config" to 2)
        File(d, ItemFolder.MARKER).writeText("""{"state": "complete"}""")
        assertEquals(ItemFolder.DeleteResult.Deleted, open(40).delete(JobState.DONE))
        assertFalse(d.exists())
        assertEquals(ItemFolder.DeleteResult.Missing, open(40).delete(null))
    }

    @Test
    fun deleteRefusesFilesAndActiveJobs() {
        // A plain file with a numeric name isn't an item folder.
        File(root, "51").writeText("x")
        assertTrue(open(51).delete(null) is ItemFolder.DeleteResult.Refused)
        assertTrue(File(root, "51").exists())
        // Queued or running: cancel first.
        val d = files(52, "b.mp4" to 1)
        assertTrue(open(52).delete(JobState.RUNNING) is ItemFolder.DeleteResult.Refused)
        assertTrue(open(52).delete(JobState.QUEUED) is ItemFolder.DeleteResult.Refused)
        assertTrue(d.exists())
    }

    /** The folder is swapped for a link after open(): delete's own check refuses, and the target stays. */
    @Test
    fun deleteRefusesAFolderSwappedForASymlinkAfterOpen() {
        val outside = tmp.newFolder("swapTarget")
        val keep = File(outside, "keep.txt").apply { writeText("keep me") }
        val f = open(61)
        Files.createSymbolicLink(File(root, "61").toPath(), outside.toPath())
        assertTrue(f.delete(null) is ItemFolder.DeleteResult.Refused)
        assertEquals("keep me", keep.readText())
        assertTrue(Files.isSymbolicLink(File(root, "61").toPath()))
    }

    @Test
    fun deleteNeverFollowsASymlinkInsideTheFolder() {
        val outside = tmp.newFolder("outside")
        val keep = File(outside, "keep.txt").apply { writeText("keep me") }
        val d = files(60, "a.mp4" to 1)
        Files.createSymbolicLink(File(d, "link-dir").toPath(), outside.toPath())
        Files.createSymbolicLink(File(d, "link-file").toPath(), keep.toPath())
        assertEquals(ItemFolder.DeleteResult.Deleted, open(60).delete(null))
        assertFalse(d.exists())
        assertEquals("keep me", keep.readText())
    }

    /** Review 1, B-L4: Delete removes the folder the dialog showed, or nothing. */
    @Test
    fun deleteRefusesWhenTheFolderIsNotTheOneShown() {
        val other = tmp.newFolder("Other")
        val shown = File(other, "80").apply { mkdirs() }
        val d = files(80, "h.mp4" to 1)
        assertTrue(open(80).delete(null, shown.path) is ItemFolder.DeleteResult.Refused)
        assertTrue(d.exists())
        assertTrue(open(80).delete(null, File(other, "0080").path) is ItemFolder.DeleteResult.Refused)
        assertEquals(ItemFolder.DeleteResult.Deleted, open(80).delete(null, d.path))
        assertFalse(d.exists())
    }

    @Test
    fun removeIfOnlyMarker() {
        val f = open(70)
        f.begin(1_000)
        f.removeIfOnlyMarker()
        assertFalse(f.exists())
        files(71, "x" to 1)
        open(71).begin(1_000)
        open(71).removeIfOnlyMarker()
        assertTrue(open(71).exists())
    }

    @Test
    fun signsOfADownload() {
        files(90, "holiday.jpg" to 10)
        assertFalse(open(90).hasSignsOfDownload())
        for ((id, name) in listOf(91L to ItemFolder.MARKER, 92L to "project.json", 93L to ".DepotDownloader", 94L to ".DepotDownloader.old")) {
            File(files(id), name).apply { if (name.startsWith(".D")) mkdirs() else writeText("{}") }
            assertTrue(name, open(id).hasSignsOfDownload())
        }
    }
}
