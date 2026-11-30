package weworkshop.mpkg

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PkgTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val entries = listOf(
        "scene.json" to "{}".toByteArray(),
        "Materials/B.tex" to ByteArray(10) { it.toByte() },
        "materials/a.tex" to ByteArray(3) { 7 },
        "materials/C.json" to ByteArray(0),
        "ünïcode/名前.json" to "x".toByteArray(),
    )

    @Test
    fun readsASyntheticPackage() {
        val f = tmp.newFile("scene.pkg").apply { writeBytes(Fixtures.pkg("PKGV0023", entries)) }
        val p = PkgFormat.read(f)
        assertEquals("PKGV0023", p.version)
        assertEquals(entries.map { it.first }, p.entries.map { it.name })
        java.io.RandomAccessFile(f, "r").use { raf ->
            for ((i, e) in p.entries.withIndex()) assertArrayEquals(entries[i].second, PkgFormat.readEntry(raf, p, e))
        }
    }

    @Test
    fun writerSortsCaseInsensitivelyAndRoundTrips() {
        val src = tmp.newFile("in.pkg").apply { writeBytes(Fixtures.pkg("PKGV0023", entries)) }
        val p = PkgFormat.read(src)
        val outs = p.entries.map { OutEntry(it.name, src, p.dataStart + it.offset, it.size) }
        val out = File(tmp.root, "out.mpkg")
        MpkgWriter.write(outs, out)
        val (ver, data, order) = Fixtures.readMpkg(out)
        assertEquals("PKGM0020", ver)
        assertEquals(listOf("materials/a.tex", "Materials/B.tex", "materials/C.json", "scene.json", "ünïcode/名前.json"), order)
        for ((n, b) in entries) assertArrayEquals(b, data[n])
        assertFalse(MpkgWriter.partFile(out).exists())
    }

    @Test
    fun tiesKeepExactOrder() {
        val a = tmp.newFile("a").apply { writeBytes(byteArrayOf(1)) }
        val outs = listOf(OutEntry("b.json", a, 0, 1), OutEntry("B.json", a, 0, 1))
        val out = File(tmp.root, "t.mpkg")
        MpkgWriter.write(outs, out)
        assertEquals(listOf("B.json", "b.json"), Fixtures.readMpkg(out).third)
    }

    @Test
    fun cancelLeavesNoPartAndKeepsTheOldFile() {
        val big = tmp.newFile("big").apply { writeBytes(ByteArray(3 shl 20)) }
        val out = File(tmp.root, "keep.mpkg").apply { writeText("old") }
        var calls = 0
        try {
            MpkgWriter.write(listOf(OutEntry("x.bin", big, 0, big.length())), out) { if (++calls > 1) throw ConvertCancelledException() }
            fail("expected a cancel")
        } catch (e: ConvertCancelledException) {
            // expected
        }
        assertEquals("old", out.readText())
        assertFalse(MpkgWriter.partFile(out).exists())
    }

    @Test
    fun replacesAnExistingFileOnlyWhenComplete() {
        val a = tmp.newFile("a").apply { writeBytes(byteArrayOf(9, 9)) }
        val out = File(tmp.root, "r.mpkg").apply { writeText("old") }
        MpkgWriter.write(listOf(OutEntry("a.bin", a, 0, 2)), out)
        assertArrayEquals(byteArrayOf(9, 9), Fixtures.readMpkg(out).second["a.bin"])
    }

    @Test
    fun refusesWhatIsNotAPackage() {
        val f = tmp.newFile("junk.pkg").apply { writeBytes(byteArrayOf(4, 0, 0, 0) + "JUNK".toByteArray()) }
        try {
            PkgFormat.read(f)
            fail()
        } catch (e: PkgFormatException) {
            assertTrue(e.message!!.contains("not a Wallpaper Engine package"))
        }
        val cut = Fixtures.pkg("PKGV0023", entries)
        val g = tmp.newFile("cut.pkg").apply { writeBytes(cut.copyOf(cut.size - 2)) }
        try {
            PkgFormat.read(g)
            fail()
        } catch (e: PkgFormatException) {
            assertTrue(e.message!!.contains("out of bounds"))
        }
    }
}
