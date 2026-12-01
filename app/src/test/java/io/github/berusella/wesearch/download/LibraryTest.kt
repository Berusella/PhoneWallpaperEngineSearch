package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * Library classification on folders built here, shaped like the real ones on the phone: items
 * from the web app's .NET DepotDownloader (binary bookkeeping, sometimes a marker), items this
 * app downloaded, a Scene whose project.json "file" lives inside scene.pkg, junk.
 */
class LibraryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val root: File by lazy { tmp.newFolder("WE-Workshop") }

    private fun item(id: String, project: String?, files: Map<String, Int> = emptyMap(), marker: String? = null, termux: Boolean = true): File {
        val d = File(root, id).apply { mkdirs() }
        if (project != null) File(d, "project.json").writeText(project)
        for ((n, size) in files) File(d, n).apply { parentFile.mkdirs() }.writeBytes(ByteArray(size))
        if (marker != null) File(d, Markers.NAME).writeText(marker)
        if (termux) {
            // The .NET tool's bookkeeping: binary protobuf files our downloader can't read.
            val dd = File(d, ".DepotDownloader").apply { mkdirs() }
            File(dd, "431960_123.manifest").writeBytes(byteArrayOf(0x0a, 0x7f, 0x00, 0x13))
            File(dd, "depot.config").writeBytes(byteArrayOf(0x0a, 0x08, 0x08, 0x01))
            File(dd, "staging").mkdirs()
        }
        return d
    }

    private fun video(title: String, file: String) = """{"title": "$title", "type": "video", "file": "$file", "preview": "preview.gif"}"""

    private fun scan(jobs: List<Job> = emptyList()) = Library.scan(root, jobs).items.associateBy { it.id }

    @Test
    fun termuxVideoWithoutMarkerIsFoundOnDisk() {
        item("3900000301", video("A video", "Some Title PC.mp4"), mapOf("Some Title PC.mp4" to 1100, "preview.gif" to 80))
        val e = scan().getValue(3900000301)
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, e.state)
        assertTrue(e.complete)
        assertEquals("Video", e.type)
        assertEquals("Some Title PC.mp4", e.mainFile)
        assertFalse(e.mainGuessed)
        assertEquals(File(root, "3900000301/Some Title PC.mp4").path, e.importPath)
        assertEquals(File(root, "3900000301/preview.gif").path, e.previewPath)
        assertNull(e.phoneNote)
        assertEquals("A video", e.title)
        assertNotNull(e.completedAt)
        // Size on disk counts the bookkeeping too.
        assertEquals(1100L + 80 + 4 + 4 + video("A video", "Some Title PC.mp4").length, e.size)
    }

    @Test
    fun completeMarkerFromTheWebApp() {
        val marker = """{
 "id": "3900000302",
 "title": "Marker title",
 "state": "complete",
 "completed_at": 1764460805.007,
 "video": "clip.mp4",
 "preview": "preview.gif",
 "size": 22779000,
 "type": "Video",
 "already_present": false
}"""
        item("3900000302", video("Project title", "clip.mp4"), mapOf("clip.mp4" to 500, "preview.gif" to 10), marker)
        val e = scan().getValue(3900000302)
        assertEquals(LibraryEntry.State.COMPLETE, e.state)
        assertEquals("Marker title", e.title) // marker first
        assertEquals(1_764_460_805_007L, e.completedAt)
    }

    @Test
    fun incompleteMarkerOrAJobWithoutCompleteMarkerIsIncomplete() {
        item("3", video("Half", "half.mp4"), mapOf("half.mp4" to 900), """{"id": "3", "state": "incomplete", "started_at": 1764460800.1}""")
        // Files pre-allocated at full size: size says nothing, the marker does.
        assertEquals(LibraryEntry.State.INCOMPLETE, scan().getValue(3).state)
        assertFalse(scan().getValue(3).complete)
        // A folder with a job record but no marker (a run that failed early) is incomplete as well.
        item("4", video("Job", "j.mp4"), mapOf("j.mp4" to 10))
        val job = Job(id = 4, title = "From the job", state = JobState.FAILED)
        assertEquals(LibraryEntry.State.INCOMPLETE, scan(listOf(job)).getValue(4).state)
        // ...and found on disk without one.
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, scan().getValue(4).state)
    }

    @Test
    fun sceneWithPackageAndCapitalisedType() {
        val project = """{"title": "A scene", "type": "Scene", "file": "scene.json", "preview": "preview.jpg"}"""
        item("3900000303", project, mapOf("scene.pkg" to 3000, "preview.jpg" to 20))
        val e = scan().getValue(3900000303)
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, e.state)
        assertEquals("Scene", e.type)
        assertEquals("scene.pkg", e.mainFile)
        // A Scene is imported as its folder.
        assertEquals(File(root, "3900000303").path, e.importPath)
        assertNull(e.phoneNote)
    }

    @Test
    fun sceneWithoutPackageIsNotComplete() {
        val project = """{"title": "Broken scene", "type": "scene", "file": "scene.json"}"""
        item("5", project, mapOf("preview.jpg" to 20, "materials/a.tex" to 70))
        val e = scan().getValue(5)
        assertEquals(LibraryEntry.State.INCOMPLETE, e.state)
        assertNull(e.mainFile) // preview is never the main file, and subfolders don't count
        assertEquals("scene.pkg not found in the folder: check the download before importing.", e.phoneNote)
    }

    @Test
    fun webAndUnknownTypesCarryANote() {
        item("6", """{"title": "Clock", "type": "web", "file": "index.html"}""", mapOf("index.html" to 30))
        item("7", """{"title": "App", "type": "application", "file": "app.exe"}""", mapOf("app.exe" to 30))
        item("8", """{"title": "Odd", "file": "x.bin"}""", mapOf("x.bin" to 30))
        val all = scan()
        assertEquals("Web", all.getValue(6).type)
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, all.getValue(6).state)
        assertTrue(all.getValue(6).phoneNote!!.startsWith("Web wallpapers"))
        assertTrue(all.getValue(7).phoneNote!!.startsWith("Application wallpapers are Windows-only"))
        assertTrue(all.getValue(8).phoneNote!!.startsWith("Unknown wallpaper type"))
    }

    @Test
    fun noProjectJsonGuessesTheLargestFile() {
        item("9", null, mapOf("preview.png" to 5000, "big.mp4" to 300, "small.txt" to 3))
        val e = scan().getValue(9)
        assertEquals(LibraryEntry.State.INCOMPLETE, e.state)
        assertEquals("big.mp4", e.mainFile)
        assertTrue(e.mainGuessed)
        assertEquals(File(root, "9/preview.png").path, e.previewPath)
    }

    @Test
    fun ignoresJunkNonNumericAndBookkeeping() {
        item("10", video("Ten", "ten.mp4"), mapOf("ten.mp4" to 10, ".DepotDownloader.old/depot.config" to 9, ".tmp.abc.json" to 1))
        File(root, "notes").mkdirs()
        File(root, "123abc").mkdirs()
        File(root, ".hidden").mkdirs()
        File(root, "12345.txt").writeText("not a folder")
        File(root, "123456789012345678901").mkdirs() // 21 digits
        val all = scan()
        assertEquals(setOf(10L), all.keys)
        assertEquals("ten.mp4", all.getValue(10).mainFile)
    }

    @Test
    fun symlinkedItemFoldersAreSkipped() {
        val outside = tmp.newFolder("elsewhere")
        File(outside, "project.json").writeText(video("Outside", "o.mp4"))
        File(outside, "o.mp4").writeBytes(ByteArray(10))
        Files.createSymbolicLink(File(root, "11").toPath(), outside.toPath())
        assertTrue(scan().isEmpty())
        // A symlinked main file doesn't count either.
        val d = item("12", video("Linked", "l.mp4"), emptyMap())
        Files.createSymbolicLink(File(d, "l.mp4").toPath(), File(outside, "o.mp4").toPath())
        assertEquals(LibraryEntry.State.INCOMPLETE, scan().getValue(12).state)
    }

    @Test
    fun newestFirstAndDownloadedIds() {
        item("20", video("Old", "a.mp4"), mapOf("a.mp4" to 1)).also { File(it, "a.mp4").setLastModified(1_000_000_000_000) }
        item("21", video("New", "b.mp4"), mapOf("b.mp4" to 1)).also { File(it, "b.mp4").setLastModified(1_700_000_000_000) }
        item("22", video("Half", "c.mp4"), mapOf("c.mp4" to 1), """{"state": "incomplete"}""")
        val s = Library.scan(root, emptyList())
        assertEquals(listOf(21L, 20L, 22L), s.items.map { it.id })
        assertEquals(setOf(20L, 21L), s.downloadedIds)
        assertTrue(s.loaded)
    }

    @Test
    fun missingRootIsAnEmptyLoadedList() {
        val s = Library.scan(File(tmp.root, "nope"), emptyList())
        assertTrue(s.loaded)
        assertTrue(s.items.isEmpty())
    }

    @Test
    fun brokenProjectAndMarkerAreIgnored() {
        item("30", "{not json", mapOf("x.mp4" to 5), marker = "[1, 2]")
        val e = scan().getValue(30)
        assertEquals(LibraryEntry.State.INCOMPLETE, e.state)
        assertTrue(e.mainGuessed)
        // A BOM in front of project.json is fine (we-browser reads utf-8-sig).
        item("31", "﻿" + video("Bom", "b.mp4"), mapOf("b.mp4" to 5))
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, scan().getValue(31).state)
    }

    // ---- resolve and delete ----------------------------------------------------------------

    @Test
    fun resolveItemDirOnlyAcceptsDirectNumericChildren() {
        assertEquals(File(root.canonicalFile, "123"), Library.resolveItemDir(root, "123"))
        for (bad in listOf("", "..", "../123", "/etc", "12/34", "abc", "1.5", "123456789012345678901", " 1", "1 ", "-1")) {
            assertNull("accepted \"$bad\"", Library.resolveItemDir(root, bad))
        }
        val outside = tmp.newFolder("victim")
        Files.createSymbolicLink(File(root, "77").toPath(), outside.toPath())
        assertNull(Library.resolveItemDir(root, "77"))
    }

    @Test
    fun deleteRemovesTheWholeFolderWithBookkeeping() {
        val d = item("40", video("Gone", "g.mp4"), mapOf("g.mp4" to 10, "sub/deep.bin" to 3), """{"state": "complete"}""")
        assertEquals(Library.DeleteResult.Deleted, Library.delete(root, "40", JobState.DONE))
        assertFalse(d.exists())
        assertEquals(Library.DeleteResult.Missing, Library.delete(root, "40", null))
    }

    @Test
    fun deleteRefusesUnsafeIdsSymlinksAndActiveJobs() {
        val outside = tmp.newFolder("keep")
        val keep = File(outside, "precious.txt").apply { writeText("keep me") }
        for (bad in listOf("..", "../keep", "/tmp", "abc", "")) {
            assertTrue(bad, Library.delete(root, bad, null) is Library.DeleteResult.Refused)
        }
        Files.createSymbolicLink(File(root, "50").toPath(), outside.toPath())
        assertTrue(Library.delete(root, "50", null) is Library.DeleteResult.Refused)
        assertTrue(keep.exists())
        // A plain file with a numeric name isn't an item folder.
        File(root, "51").writeText("x")
        assertTrue(Library.delete(root, "51", null) is Library.DeleteResult.Refused)
        // Queued or running: cancel first.
        val d = item("52", video("Busy", "b.mp4"), mapOf("b.mp4" to 1))
        assertTrue(Library.delete(root, "52", JobState.RUNNING) is Library.DeleteResult.Refused)
        assertTrue(Library.delete(root, "52", JobState.QUEUED) is Library.DeleteResult.Refused)
        assertTrue(d.exists())
    }

    @Test
    fun deleteNeverFollowsASymlinkInsideTheFolder() {
        val outside = tmp.newFolder("outside")
        val keep = File(outside, "keep.txt").apply { writeText("keep me") }
        val d = item("60", video("Links", "a.mp4"), mapOf("a.mp4" to 1))
        Files.createSymbolicLink(File(d, "link-dir").toPath(), outside.toPath())
        Files.createSymbolicLink(File(d, "link-file").toPath(), keep.toPath())
        assertEquals(Library.DeleteResult.Deleted, Library.delete(root, "60", null))
        assertFalse(d.exists())
        assertTrue(keep.exists())
        assertEquals("keep me", keep.readText())
    }

    @Test
    fun removeIfOnlyMarker() {
        val d = File(root, "70").apply { mkdirs() }
        Markers.writeIncomplete(d, 70, 1_000)
        Library.removeIfOnlyMarker(d)
        assertFalse(d.exists())
        val e = item("71", null, mapOf("x" to 1))
        Markers.writeIncomplete(e, 71, 1_000)
        Library.removeIfOnlyMarker(e)
        assertTrue(e.exists())
    }

    /** Review 1, D-L2 / B-L4: "0123" is not item 123, so one id never gives two rows (one lazy key twice). */
    @Test
    fun onlyTheCanonicalSpellingOfAnIdIsListed() {
        item("123", video("Real", "r.mp4"), mapOf("r.mp4" to 1))
        item("0123", video("Padded", "p.mp4"), mapOf("p.mp4" to 1))
        item("0", video("Zero", "z.mp4"), mapOf("z.mp4" to 1))
        val s = Library.scan(root, emptyList())
        assertEquals(listOf(123L), s.items.map { it.id })
        assertEquals(File(root.canonicalFile, "123").path, s.items.single().dirPath)
    }

    /** Review 1, B-L5: a numeric folder without any sign of a download is not listed (and so never offered for Delete). */
    @Test
    fun onlyFoldersWithAMarkerBookkeepingOrProjectAreListed() {
        File(root, "2023").apply { mkdirs() }.also { File(it, "holiday.jpg").writeBytes(ByteArray(10)) }
        item("2024", null, mapOf("x.bin" to 1), termux = false) // nothing that marks a download
        item("31", video("Termux, no marker", "t.mp4"), mapOf("t.mp4" to 5), termux = false) // project.json only
        item("32", null, mapOf("a.bin" to 1), marker = """{"state": "incomplete"}""", termux = false)
        item("33", null, mapOf("a.bin" to 1)) // .DepotDownloader only
        item("34", null, emptyMap(), termux = false).also { File(it, ".DepotDownloader.old").mkdirs() }
        File(root, "35").mkdirs() // a queued job's folder, before anything is written
        val ids = Library.scan(root, listOf(Job(id = 35, title = "Queued", state = JobState.QUEUED))).items.map { it.id }.toSet()
        assertEquals(setOf(31L, 32L, 33L, 34L, 35L), ids)
        assertEquals(LibraryEntry.State.FOUND_ON_DISK, scan().getValue(31).state)
    }

    /** Review 1, B-L4: Delete removes the folder the dialog showed, or nothing. */
    @Test
    fun deleteRefusesWhenTheFolderIsNotTheOneShown() {
        val other = tmp.newFolder("Other")
        val shown = File(other, "80").apply { mkdirs() }
        val d = item("80", video("Here", "h.mp4"), mapOf("h.mp4" to 1))
        assertTrue(Library.delete(root, "80", null, shown.path) is Library.DeleteResult.Refused)
        assertTrue(d.exists())
        assertTrue(Library.delete(root, "80", null, File(other, "0080").path) is Library.DeleteResult.Refused)
        assertEquals(Library.DeleteResult.Deleted, Library.delete(root, "80", null, d.path))
        assertFalse(d.exists())
    }
}
