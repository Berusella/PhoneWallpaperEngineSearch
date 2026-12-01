package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SmallPartsTest {
    @Test
    fun reductionFormula() {
        assertEquals(Size(1920, 296), Pixels.reduce(Size(3840, 587), 2))
        assertEquals(Size(480, 764), Pixels.reduce(Size(956, 1527), 2))
        assertEquals(Size(232, 292), Pixels.reduce(Size(465, 582), 2))
        assertEquals(Size(1920, 1080), Pixels.reduce(Size(3840, 2160), 2))
        assertEquals(Size(960, 540), Pixels.reduce(Size(3840, 2160), 4))
        assertEquals(Size(3840, 2160), Pixels.reduce(Size(3840, 2160), 1))
        assertEquals(4, Pixels.reduce(3, 4))
        assertEquals(4, Pixels.reduce(1, 2))
    }

    @Test
    fun autoQuality() {
        // the phone: 2280 pixels on the long edge
        assertEquals(1, Quality.autoDivisor(Size(3840, 2160), 2280))
        assertEquals(1, Quality.autoDivisor(Size(1080, 1920), 2280))
        assertEquals(2, Quality.autoDivisor(Size(7680, 4320), 2280))
        assertEquals(4, Quality.autoDivisor(Size(15360, 8640), 2280))
        assertEquals(2, Quality.autoDivisor(Size(4560, 100), 2280)) // exactly the screen at half
        assertEquals(1, Quality.autoDivisor(Size(4552, 100), 2280)) // 2276 at half
        assertEquals(4, Quality.autoDivisor(Size(3840, 2160), 960))
        assertEquals(1, Quality.autoDivisor(null, 2280))
        assertEquals(2, Quality.divisorFor(Quality.HALF, Size(100, 100), 2280))
        assertEquals(Quality.AUTO, Quality.of("bogus"))
        assertEquals(Quality.QUARTER, Quality.of("quarter"))
    }

    @Test
    fun sceneJsonTextureReduction() {
        val out = String(SceneJson.addTextureReduction(Fixtures.SCENE_JSON.toByteArray(), 2))
        assertEquals(Fixtures.SCENE_JSON.replace("\"general\" : \r\n\t{", "\"general\" : \r\n\t{\r\n\t\t\"texturereduction\" : 2,"), out)
        val lf = "{\n\t\"general\" : {\n\t\t\"x\" : 1\n\t}\n}"
        assertEquals("{\n\t\"general\" : {\n\t\t\"texturereduction\" : 4,\n\t\t\"x\" : 1\n\t}\n}", String(SceneJson.addTextureReduction(lf.toByteArray(), 4)))
        // C-L7: an empty general gets no trailing comma, and the result is JSON.
        val empty = String(SceneJson.addTextureReduction("{\n\t\"general\" : {},\n\t\"objects\" : []\n}".toByteArray(), 2))
        assertEquals("{\n\t\"general\" : {\n\t\t\"texturereduction\" : 2},\n\t\"objects\" : []\n}", empty)
        assertTrue(MiniJson.parseOrNull(empty) != null)
        val emptySpaced = String(SceneJson.addTextureReduction("{\n\t\"general\" : {\n\t}\n}".toByteArray(), 2))
        assertTrue(emptySpaced, MiniJson.parseOrNull(emptySpaced) != null)
        for (bad in listOf("{\n\t\"camera\" : {}\n}", "{\n\t\"general\" : {\n\t\t\"texturereduction\" : 2\n\t}\n}", "{\n\t\t\"general\" : {}\n}")) {
            try {
                SceneJson.addTextureReduction(bad.toByteArray(), 2)
                fail(bad)
            } catch (e: IllegalStateException) {
                // refused
            }
        }
    }

    @Test
    fun reducibleTextures() {
        assertTrue(SceneConverter.isReducible("materials/a.tex"))
        assertTrue(SceneConverter.isReducible("Materials\\B.tex"))
        assertFalse(SceneConverter.isReducible("materials/masks/m.tex"))
        assertFalse(SceneConverter.isReducible("effects/a.tex"))
    }

    @Test
    fun fileNames() {
        assertEquals("3428956359 - Swing till Death.mpkg", OutputNames.fileName(3428956359, "Swing till Death"))
        assertEquals("1 - etc passwd.mpkg", OutputNames.fileName(1, "../../etc/passwd"))
        assertEquals("1 - a b c.mpkg", OutputNames.fileName(1, "a\\b/c"))
        assertEquals("1 - Night lanterns.mpkg", OutputNames.fileName(1, "Night 🏮 lanterns 🌸"))
        assertEquals("1 - 夜の桜.mpkg", OutputNames.fileName(1, "夜の桜"))
        assertEquals("1 - Tab here.mpkg", OutputNames.fileName(1, "Tab\there\u0000\u0007"))
        assertEquals("1 - hidden.mpkg", OutputNames.fileName(1, "...hidden..."))
        assertEquals("1 - What now.mpkg", OutputNames.fileName(1, "What: now?*<>|\""))
        assertEquals("7.mpkg", OutputNames.fileName(7, ""))
        assertEquals("7.mpkg", OutputNames.fileName(7, null))
        assertEquals("7.mpkg", OutputNames.fileName(7, "😀😀 .. //"))
        assertEquals("7.mpkg", OutputNames.fileName(7, "​‮"))
        val long = OutputNames.fileName(9, "x".repeat(500))
        assertEquals("9 - " + "x".repeat(OutputNames.MAX_TITLE_CHARS) + ".mpkg", long)
        val wide = OutputNames.sanitizeTitle("漢".repeat(200))!!
        assertTrue(wide.toByteArray().size <= OutputNames.MAX_TITLE_BYTES)
        assertTrue(OutputNames.fileName(9, "漢".repeat(200)).toByteArray().size < 255)
        assertEquals("a b", OutputNames.sanitizeTitle("a   \n  b"))
    }

    @Test
    fun idsFromFileNames() {
        assertEquals(3428956359L, OutputNames.idOf("3428956359 - Swing till Death.mpkg"))
        assertEquals(7L, OutputNames.idOf("7.mpkg"))
        assertNull(OutputNames.idOf("3428956359-A.mpkg"))
        assertNull(OutputNames.idOf("x.mpkg"))
        assertNull(OutputNames.idOf("0.mpkg"))
        assertNull(OutputNames.idOf(".7.mpkg.part"))
        assertTrue(OutputNames.isPart(".7 - a.mpkg.part"))
        assertFalse(OutputNames.isPart("7.mpkg"))
    }

    private fun plan(vararg t: PlannedTexture) = ScenePlan("PKGV0023", t.size, 40_000_000, t.toList(), emptyList(), true)
    private fun colour(w: Int, h: Int, name: String = "materials/a.tex") =
        PlannedTexture(name, TexKind.MATERIALIZE, Size(w, h), entryBytes = 9_000_000, payloadBytes = 9_000_000, images = 1, reducible = true)

    @Test
    fun admissionMemory() {
        val p = plan(colour(3840, 2160), colour(465, 582, "materials/b.tex"))
        val full = Admission.need(p, 1, lz4 = true, decodedOnHeap = false)
        val half = Admission.need(p, 2, lz4 = true, decodedOnHeap = false)
        // 9 + 9 MB source, 33 MB RGBA, 33 MB LZ4 buffer, margin
        assertTrue(full.heapBytes in 95_000_000L..110_000_000L)
        assertTrue(half.heapBytes < full.heapBytes * 6 / 10)
        assertEquals(Size(3840, 2160), full.heapFor!!.size)
        assertNull(Admission.problem(full, availableHeap = 200_000_000, freeDisk = 1_000_000_000, divisor = 1))
        val msg = Admission.problem(full, availableHeap = 60_000_000, freeDisk = 1_000_000_000, divisor = 1)!!
        assertTrue(msg, msg.startsWith("Not enough memory for the largest texture (3840 × 2160)"))
        assertTrue(msg, msg.contains("Choose Half or Quarter"))
        assertNull(Admission.problem(half, availableHeap = 60_000_000, freeDisk = 1_000_000_000, divisor = 2))
        val onHeap = Admission.need(p, 1, lz4 = true, decodedOnHeap = true)
        assertEquals(full.heapBytes + 3840L * 2160 * 4, onHeap.heapBytes)
    }

    @Test
    fun admissionDisk() {
        val p = plan(colour(3840, 2160))
        val n = Admission.need(p, 1, lz4 = false, decodedOnHeap = false)
        // spool 33 MB + package (40 - 9 + 33 MB) + margin
        assertTrue(n.diskBytes in 97_000_000L..110_000_000L)
        val msg = Admission.problem(n, availableHeap = Long.MAX_VALUE, freeDisk = 50_000_000, divisor = 1)!!
        assertTrue(msg, msg.startsWith("Not enough free space: converting needs about"))
        assertNull(Admission.problem(n, availableHeap = Long.MAX_VALUE, freeDisk = null, divisor = 1))
    }
}
