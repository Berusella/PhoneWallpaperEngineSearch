package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/** Crafted packages and textures (review 1-C): they must end in a plain error, never an OOM or an index exception. */
class HostileInputTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val decoder = ImageIoDecoder()

    /** A package header for entries of the given sizes (offsets back to back); the data is written by the caller. */
    private fun pkgHeader(entries: List<Pair<String, Long>>): ByteArray {
        val o = ByteArrayOutputStream()
        val vb = "PKGV0023".toByteArray()
        o.write(Le.bytes(vb.size)); o.write(vb)
        o.write(Le.bytes(entries.size))
        var off = 0L
        for ((name, size) in entries) {
            val nb = name.toByteArray()
            o.write(Le.bytes(nb.size)); o.write(nb)
            o.write(Le.bytes(off.toInt())); o.write(Le.bytes(size.toInt()))
            off += size
        }
        return o.toByteArray()
    }

    private fun withInt(b: ByteArray, at: Int, v: Int): ByteArray = b.copyOf().also { Le.bytes(v).copyInto(it, at) }

    // C-L1
    @Test
    fun mipSizeNearIntMaxIsAFormatError() {
        val ok = Fixtures.tex(container = "TEXB0001", texW = 4, texH = 4, images = listOf(listOf(Fixtures.Mip(2, 2, ByteArray(8)), Fixtures.Mip(1, 1, ByteArray(4)))))
        // TEXV0005\0 TEXI0001\0 (18) + 7 ints (28) + TEXB0001\0 (9) + count (4) + mip count (4) + w, h (8): the first size.
        for (v in listOf(Int.MAX_VALUE, Int.MAX_VALUE - 10, -1)) {
            try {
                Tex.parse(withInt(ok, 71, v))
                fail("size $v accepted")
            } catch (e: TexFormatException) {
                // expected
            }
        }
        // The last mip's size too: it must not parse with a negative tail.
        val lastSizeAt = ok.size - 4 - 4
        try {
            Tex.parse(withInt(ok, lastSizeAt, Int.MAX_VALUE))
            fail("last size accepted")
        } catch (e: TexFormatException) {
            // expected
        }
    }

    @Test
    fun parsingFromTheFileGivesTheSameAsFromAnArray() {
        val samples = listOf(
            Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_MP4, videoMp4 = 1, v4Condition = true, images = listOf(listOf(Fixtures.Mip(8, 8, ByteArray(12))))),
            Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(8, 8, ByteArray(5000) { it.toByte() }))), tail = "TEXS0003".toByteArray()),
            Fixtures.tex(container = "TEXB0002", texW = 4, texH = 4, images = listOf(listOf(Fixtures.Mip(2, 2, ByteArray(9), lz4 = true, decompressed = 40)))),
        )
        for (b in samples) {
            val f = File(tmp.root, "t.bin")
            f.writeBytes(ByteArray(7) + b + ByteArray(3))
            val a = Tex.parse(b)
            val c = RandomAccessFile(f, "r").use { Tex.parse(it, 7, b.size) }
            assertEquals(a.container, c.container)
            assertEquals(a.tailStart, c.tailStart)
            assertEquals(a.totalSize, c.totalSize)
            assertEquals(a.images.map { im -> im.map { listOf(it.w, it.h, it.lz4, it.decompressed, it.dataOff, it.dataLen) } }, c.images.map { im -> im.map { listOf(it.w, it.h, it.lz4, it.decompressed, it.dataOff, it.dataLen) } })
        }
    }

    // C-M4
    @Test
    fun lz4SizeTheDataCantProduceIsRefusedBeforeAllocating() {
        val bomb = Fixtures.tex(texW = 16, texH = 16, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(16, 16, ByteArray(40) { 0x11 }, lz4 = true, decompressed = 0x7ffffff0))))
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/bomb.tex" to bomb))
        try {
            SceneConverter.plan(dir, decoder)
            fail("planned")
        } catch (e: ConvertException) {
            assertTrue(e.message, e.message!!.contains("bomb.tex"))
        }
        try {
            Lz4.decompress(ByteArray(40), 0, 40, 0x7ffffff0)
            fail("decompressed")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun aLargeCopiedTextureIsNotLoaded() {
        // A 900 MB video texture (a sparse file): more than the test JVM's heap. Only its header may be read.
        val dataLen = 900L * 1024 * 1024
        val head = Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_MP4, videoMp4 = 1, v4Condition = true, images = listOf(listOf(Fixtures.Mip(8, 8, ByteArray(0)))))
        val texHead = withInt(head, head.size - 4, dataLen.toInt())
        val scene = Fixtures.SCENE_JSON.toByteArray()
        val dir = tmp.newFolder("big")
        val hdr = pkgHeader(listOf("scene.json" to scene.size.toLong(), "materials/clip.tex" to texHead.size + dataLen))
        RandomAccessFile(File(dir, "scene.pkg"), "rw").use {
            it.write(hdr); it.write(scene); it.write(texHead)
            it.setLength(hdr.size + scene.size + texHead.size + dataLen)
        }
        File(dir, "project.json").writeText("{\"title\":\"x\",\"type\":\"scene\"}")
        val plan = SceneConverter.plan(dir, decoder)
        assertEquals(TexKind.VIDEO, plan.textures.single().kind)
    }

    // C-L2
    @Test
    fun overlappingEntriesAreRefused() {
        val blob = ByteArray(1000) { 7 }
        val o = ByteArrayOutputStream()
        val vb = "PKGV0023".toByteArray()
        o.write(Le.bytes(vb.size)); o.write(vb)
        o.write(Le.bytes(3))
        for (name in listOf("a.json", "b.json", "c.json")) {
            o.write(Le.bytes(name.length)); o.write(name.toByteArray())
            o.write(Le.bytes(0)); o.write(Le.bytes(blob.size))
        }
        o.write(blob)
        val f = File(tmp.root, "overlap.pkg").apply { writeBytes(o.toByteArray()) }
        try {
            PkgFormat.read(f)
            fail("read")
        } catch (e: PkgFormatException) {
            assertTrue(e.message, e.message!!.contains("overlap"))
        }
        // Empty entries may share an offset; back-to-back entries are fine.
        val ok = Fixtures.pkg("PKGV0023", listOf("x" to ByteArray(0), "y" to ByteArray(0), "z" to ByteArray(5), "w" to ByteArray(3)))
        assertEquals(4, PkgFormat.read(File(tmp.root, "ok.pkg").apply { writeBytes(ok) }).entries.size)
    }

    // C-L3
    @Test
    fun manyLargeEffectFilesConvertWithinTheCacheBound() {
        val big = ("{\"x\":\"" + "a".repeat(900_000) + "\"}").toByteArray()
        val jsons = (1..20).map { "effects/e$it.json" to big }
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = jsons)
        val r = SceneConverter.convert(dir, File(tmp.root, "out.mpkg"), File(tmp.root, "work"), ConvertOptions(decodedOnHeap = true), decoder)
        assertEquals(20, Fixtures.readMpkg(r.out).second.keys.count { it.startsWith("effects/") })
        assertTrue(20L * big.size > SceneConverter.MAX_JSON_CACHE)
    }

    // C-L10
    @Test
    fun unsafeEntryNamesAreRefused() {
        for (bad in listOf("../../evil.txt", "a/../b.txt", "/abs.txt", "\\abs.txt", "C:evil.txt", "a\\..\\b", "nul\u0000.txt", "")) {
            assertTrue(bad, PkgFormat.unsafeName(bad))
            val dir = Fixtures.sceneDir(tmp.newFolder(), extraTex = listOf(bad to ByteArray(3)))
            try {
                SceneConverter.plan(dir, decoder)
                fail("planned with $bad")
            } catch (e: ConvertException) {
                assertTrue(e.message, e.message!!.contains("unsafe name"))
            }
        }
        for (ok in listOf("materials/a.tex", "shaders/workshop/123/effects/x.frag", "a..b.txt", ".hidden", "scene.json")) assertTrue(ok, !PkgFormat.unsafeName(ok))
    }

    // C-L6
    @Test
    fun theWorkFolderKeepsFilesThatAreNotTheConvertersOwn() {
        val work = tmp.newFolder("mywork")
        val keep = mapOf("firmware.bin" to "f", "000.bin" to "zero", "notes.txt" to "n")
        for ((n, v) in keep) File(work, n).writeText(v)
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        SceneConverter.convert(dir, File(tmp.root, "o.mpkg"), work, ConvertOptions(decodedOnHeap = true), decoder)
        assertEquals(keep.keys, work.list()!!.toSet())
        for ((n, v) in keep) assertEquals(v, File(work, n).readText())
        // An empty work folder is removed afterwards, as before.
        val empty = File(tmp.root, "w2")
        SceneConverter.convert(dir, File(tmp.root, "o2.mpkg"), empty, ConvertOptions(decodedOnHeap = true), decoder)
        assertTrue(!empty.exists())
    }

    // C-L9 (core part): a damaged image is a plain ConvertException, not an IIOException.
    @Test
    fun aDamagedPngIsAPlainError() {
        val png = Fixtures.png(10, 6, Fixtures::pattern)
        val cut = png.copyOf(20) // signature and part of IHDR
        val tex = Fixtures.tex(texW = 16, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(10, 6, cut))))
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/cut.tex" to tex))
        try {
            SceneConverter.plan(dir, decoder)
            fail("planned")
        } catch (e: ConvertException) {
            assertTrue(e.message, e.message!!.contains("cut.tex"))
        }
    }

    // C-L11
    @Test
    fun paddingAfterTheImagesDoesNotMakeATextureAnimated() {
        val png = Fixtures.png(8, 8, Fixtures::pattern)
        val padded = Tex.parse(Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(8, 8, png))), tail = ByteArray(16)))
        assertTrue(!padded.isAnimated)
        assertTrue(padded.isPassthrough)
        val gif = Tex.parse(Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(8, 8, png))), tail = "TEXS0003".toByteArray() + ByteArray(8)))
        assertTrue(gif.isAnimated)
    }

    @Test
    fun lz4BoundDoesNotOverflow() {
        try {
            Lz4.bound(Int.MAX_VALUE - 8)
            fail("bound accepted")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(100 + 0 + 16, Lz4.bound(100))
    }

    @Test
    fun outOfMemoryWhileReadingATextureBecomesAPlainError() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        val oomDecoder = object : ImageDecoder {
            override fun bounds(data: ByteArray, off: Int, len: Int): Size? = throw OutOfMemoryError("test")
            override fun decode(data: ByteArray, off: Int, len: Int): DecodedImage = throw OutOfMemoryError("test")
        }
        try {
            SceneConverter.plan(dir, oomDecoder)
            fail("planned")
        } catch (e: ConvertException) {
            assertTrue(e.message, e.message!!.startsWith("Not enough memory"))
        }
    }
}
