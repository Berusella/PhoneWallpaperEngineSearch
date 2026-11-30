package io.github.berusella.wesearch.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * `.we-browser.json` must read and write exactly like we-browser's downloads.py. The expected
 * text below is what Python's `json.dump(data, f, indent=1)` printed for the same values
 * (incomplete marker from `_run_inner`, complete marker from `_complete`).
 */
class MarkersTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun incompleteMarkerIsByteForByteWhatPythonWrites() {
        val expected = "{\n \"id\": \"3900000001\",\n \"state\": \"incomplete\",\n \"started_at\": 1764460800.123\n}"
        assertEquals(expected, Markers.encode(Markers.incompleteFields(3_900_000_001, 1_764_460_800_123)))
    }

    @Test
    fun completeMarkerIsByteForByteWhatPythonWrites() {
        // json.dump escapes non-ASCII (ensure_ascii) and quotes; None -> null, False -> false.
        val expected = "{\n \"id\": \"3900000001\",\n \"title\": \"\\u591c\\u306e\\u685c \\\"Night\\\"\",\n \"state\": \"complete\",\n" +
            " \"completed_at\": 1764460805.007,\n \"video\": \"scene.pkg\",\n \"preview\": null,\n \"size\": 18104333,\n" +
            " \"type\": \"Scene\",\n \"already_present\": false\n}"
        val fields = Markers.completeFields(
            3_900_000_001, "夜の桜 \"Night\"", 1_764_460_805_007, "scene.pkg", null, 18_104_333, "Scene", alreadyPresent = false,
        )
        assertEquals(expected, Markers.encode(fields))
    }

    @Test
    fun secondsLikePythonFloats() {
        assertEquals(Markers.V.Num("1764460800.0"), Markers.seconds(1_764_460_800_000))
        assertEquals(Markers.V.Num("1764460800.12"), Markers.seconds(1_764_460_800_120))
        assertEquals(Markers.V.Num("1764460800.005"), Markers.seconds(1_764_460_800_005))
    }

    @Test
    fun writeThenReadBack() {
        val d = tmp.newFolder("3900000002")
        Markers.writeIncomplete(d, 3_900_000_002, 1_000_500)
        val inc = Markers.read(d)!!
        assertEquals("incomplete", inc.state)
        assertFalse(inc.complete)
        Markers.writeComplete(d, 3_900_000_002, "Title", 1_764_460_805_007, "clip.mp4", "preview.gif", 1234, "Video", false)
        val m = Markers.read(d)!!
        assertTrue(m.complete)
        assertEquals("Title", m.title)
        assertEquals(1_764_460_805_007L, m.completedAtMs)
        assertEquals("clip.mp4", m.video)
        assertEquals("preview.gif", m.preview)
        assertEquals(1234L, m.size)
        assertEquals("Video", m.type)
        // No temp files left behind.
        assertEquals(listOf(Markers.NAME), d.list()!!.toList())
    }

    @Test
    fun readsTheWebAppsMarkers() {
        // The key set and value types of the markers in the phone's Download/WE-Workshop (values invented).
        val d = tmp.newFolder("3900000304")
        File(d, Markers.NAME).writeText(
            "{\n \"id\": \"3900000304\",\n \"title\": \"Some scene\",\n \"state\": \"complete\",\n \"completed_at\": 1764000000.5,\n" +
                " \"video\": \"scene.pkg\",\n \"preview\": \"preview.jpg\",\n \"size\": 18500000,\n \"type\": \"Scene\",\n \"already_present\": false\n}",
        )
        val m = Markers.read(d)!!
        assertTrue(m.complete)
        assertEquals(1_764_000_000_500L, m.completedAtMs)
        assertEquals("scene.pkg", m.video)
        // An integer time works too.
        File(d, Markers.NAME).writeText("""{"id": "1", "state": "complete", "completed_at": 1764000000, "video": "a.mp4"}""")
        assertEquals(1_764_000_000_000L, Markers.read(d)!!.completedAtMs)
    }

    @Test
    fun refusesSymlinksAndHugeFiles() {
        val d = tmp.newFolder("item")
        val real = tmp.newFile("real.json").apply { writeText("""{"state": "complete"}""") }
        Files.createSymbolicLink(File(d, Markers.NAME).toPath(), real.toPath())
        assertNull(Markers.read(d))
        val e = tmp.newFolder("item2")
        File(e, Markers.NAME).writeText("{\"state\": \"complete\", \"pad\": \"" + "x".repeat(2_100_000) + "\"}")
        assertNull(Markers.read(e))
    }
}
