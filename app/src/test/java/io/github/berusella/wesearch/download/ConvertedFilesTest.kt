package io.github.berusella.wesearch.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Converted packages are recognised from disk by name, so the state survives a reinstall. */
class ConvertedFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun recognisedByName() {
        val dir = tmp.newFolder("WE-Mpkg")
        File(dir, "5 - Night.mpkg").writeText("a")
        File(dir, "6.mpkg").writeText("bb")
        File(dir, ".7 - x.mpkg.part").writeText("c")
        File(dir, "3428956359-A.mpkg").writeText("d")
        File(dir, "notes.txt").writeText("e")
        File(dir, "8 - folder.mpkg").mkdirs()
        val m = Library.convertedFiles(dir)
        assertEquals(setOf(5L, 6L), m.keys)
        assertEquals(2L, m[6]!!.bytes)
        assertEquals("5 - Night.mpkg", m[5]!!.name)
        assertEquals(emptyMap<Long, ConvertedFile>(), Library.convertedFiles(File(dir, "missing")))
        assertEquals(emptyMap<Long, ConvertedFile>(), Library.convertedFiles(null))
    }

    @Test
    fun newestWinsAndScanAttachesIt() {
        val root = tmp.newFolder("WE-Workshop")
        val item = File(root, "5").apply { mkdirs() }
        File(item, "project.json").writeText("{\"title\":\"Night\",\"type\":\"scene\"}")
        File(item, "scene.pkg").writeText("x")
        File(root, "6").mkdirs()
        File(root, "6/project.json").writeText("{\"title\":\"Six\",\"type\":\"scene\"}") // listed only with a sign of a download (B-L5)
        val out = tmp.newFolder("WE-Mpkg")
        File(out, "5 - Old.mpkg").apply { writeText("old"); setLastModified(1_000_000) }
        File(out, "5 - Night.mpkg").apply { writeText("new"); setLastModified(2_000_000) }
        val s = Library.scan(root, emptyList(), out)
        assertEquals("5 - Night.mpkg", s.entry(5)!!.converted!!.name)
        assertNull(s.entry(6)!!.converted)
        assertNull(Library.scan(root, emptyList()).entry(5)!!.converted)
    }
}
