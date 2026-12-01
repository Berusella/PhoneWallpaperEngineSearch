package io.github.berusella.wesearch.convert

import io.github.berusella.wesearch.download.ConvertedFile
import io.github.berusella.wesearch.download.LibraryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.mpkg.ConvertProgress
import weworkshop.mpkg.Quality
import weworkshop.mpkg.Size

class PhoneStatesTest {
    private val file = ConvertedFile("5 - Night.mpkg", "/sd/Download/WE-Mpkg/5 - Night.mpkg", 10_000_000, modifiedAt = 2_000)

    private fun entry(type: String?, state: LibraryEntry.State = LibraryEntry.State.COMPLETE, converted: ConvertedFile? = null) = LibraryEntry(
        id = 5, title = "Night", type = type, state = state, mainFile = "scene.pkg", mainGuessed = false, dirPath = "/sd/WE-Workshop/5",
        importPath = "/sd/WE-Workshop/5", previewPath = null, size = 1, completedAt = 1, phoneNote = null, converted = converted,
    )

    @Test
    fun onlyCompleteScenes() {
        assertNull(PhoneStates.of(entry("Video"), ConversionsState()))
        assertNull(PhoneStates.of(entry("Web"), ConversionsState()))
        assertNull(PhoneStates.of(entry("Application"), ConversionsState()))
        assertNull(PhoneStates.of(entry("Scene", LibraryEntry.State.INCOMPLETE), ConversionsState()))
        assertNull(PhoneStates.of(null, ConversionsState()))
        assertEquals(PhoneState.NotConverted, PhoneStates.of(entry("Scene"), ConversionsState()))
        assertEquals(PhoneState.NotConverted, PhoneStates.of(entry("Scene", LibraryEntry.State.FOUND_ON_DISK), ConversionsState()))
    }

    @Test
    fun runningAndQueued() {
        val req = ConvertRequest(5, "Night", Quality.HALF)
        val running = ConversionsState(running = ConvertRunning(req, ConvertProgress(ConvertProgress.Step.TEXTURE, 3, 6)))
        val s = PhoneStates.of(entry("Scene", converted = file), running) as PhoneState.Converting
        assertEquals("Converting · texture 3 of 6", s.text)
        assertTrue(s.fraction > 0.2f && s.fraction < 0.5f)
        val cancelling = running.copy(running = running.running!!.copy(cancelling = true))
        assertEquals("Cancelling", (PhoneStates.of(entry("Scene"), cancelling) as PhoneState.Converting).text)
        assertEquals(PhoneState.Queued, PhoneStates.of(entry("Scene"), ConversionsState(queued = listOf(req))))
    }

    @Test
    fun convertedWithAndWithoutRecord() {
        val rec = ConvertRecord(5, file.name, "auto", 2, file.bytes, listOf("Sound removed; Wallpaper Engine on Android is silent."), at = 2_000)
        val c = PhoneStates.of(entry("Scene", converted = file), ConversionsState(records = mapOf(5L to rec))) as PhoneState.Converted
        assertEquals("Converted · Half · 10.0 MB", c.summary)
        assertEquals(1, c.notes.size)
        // after a reinstall converted.json is gone: the file is still recognised
        val bare = PhoneStates.of(entry("Scene", converted = file), ConversionsState()) as PhoneState.Converted
        assertEquals("Converted · 10.0 MB", bare.summary)
        // a record for another file name (renamed title) is not used
        val other = PhoneStates.of(entry("Scene", converted = file), ConversionsState(records = mapOf(5L to rec.copy(file = "5 - Old.mpkg")))) as PhoneState.Converted
        assertNull(other.quality)
    }

    @Test
    fun olderConverterRevisionIsOutdated() {
        val old = ConvertRecord(5, file.name, "auto", 1, file.bytes, emptyList(), at = 2_000)
        val c = PhoneStates.of(entry("Scene", converted = file), ConversionsState(records = mapOf(5L to old))) as PhoneState.Converted
        assertTrue("a record without revision comes from 0.9", c.outdated)
        assertEquals("Original · 10.0 MB", c.sizeText)
        val now = old.copy(revision = weworkshop.mpkg.SceneConverter.REVISION)
        assertFalse((PhoneStates.of(entry("Scene", converted = file), ConversionsState(records = mapOf(5L to now))) as PhoneState.Converted).outdated)
        // no record (reinstall): unknown, not flagged
        assertFalse((PhoneStates.of(entry("Scene", converted = file), ConversionsState()) as PhoneState.Converted).outdated)
        // converted.json from 0.9 reads with revision 1
        val json = io.github.berusella.wesearch.data.JsonStore.JSON.decodeFromString(
            io.github.berusella.wesearch.convert.ConvertFile.serializer(),
            "{\"v\":1,\"records\":[{\"id\":5,\"file\":\"x.mpkg\",\"quality\":\"auto\",\"divisor\":1,\"bytes\":3,\"at\":1}]}",
        )
        assertEquals(1, json.records.single().revision)
    }

    @Test
    fun failures() {
        val f = ConvertFailure(5, "Not enough free space.", at = 3_000)
        val failed = PhoneStates.of(entry("Scene", converted = file), ConversionsState(failures = mapOf(5L to f))) as PhoneState.Failed
        assertEquals("Not enough free space.", failed.reason)
        assertEquals(file.path, failed.previous!!.path)
        // an older failure than the file on disk: the file wins
        val old = f.copy(at = 1_000)
        assertTrue(PhoneStates.of(entry("Scene", converted = file), ConversionsState(failures = mapOf(5L to old))) is PhoneState.Converted)
        assertTrue(PhoneStates.of(entry("Scene"), ConversionsState(failures = mapOf(5L to old))) is PhoneState.Failed)
    }

    @Test
    fun sheetLines() {
        val big = Size(3840, 2160)
        assertEquals("Auto · Original, 3840 × 2160", PhoneStates.optionLine(Quality.AUTO, big, 2280))
        assertEquals("Original · 3840 × 2160", PhoneStates.optionLine(Quality.ORIGINAL, big, 2280))
        assertEquals("Half · 1920 × 1080", PhoneStates.optionLine(Quality.HALF, big, 2280))
        assertEquals("Quarter · 960 × 540", PhoneStates.optionLine(Quality.QUARTER, big, 2280))
        assertEquals("Auto · Half, 3840 × 2160", PhoneStates.optionLine(Quality.AUTO, Size(7680, 4320), 2280))
        assertEquals("Half", PhoneStates.optionLine(Quality.HALF, null, 2280))
        assertEquals("Auto", PhoneStates.optionLine(Quality.AUTO, null, 2280))
    }
}
