package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TexTest {
    private val data = ByteArray(12) { it.toByte() }

    @Test
    fun texb0001() {
        val t = Tex.parse(Fixtures.tex(container = "TEXB0001", texW = 4, texH = 4, images = listOf(listOf(Fixtures.Mip(2, 2, data)))))
        assertEquals("TEXB0001", t.container)
        assertEquals(-1, t.imageFormat)
        val m = t.images[0][0]
        assertEquals(2, m.w); assertEquals(0, m.lz4); assertEquals(12, m.dataLen)
        assertFalse(t.isPassthrough)
    }

    @Test
    fun texb0002And0003() {
        val t2 = Tex.parse(Fixtures.tex(container = "TEXB0002", texW = 4, texH = 4, images = listOf(listOf(Fixtures.Mip(2, 2, data, lz4 = true, decompressed = 40)))))
        assertEquals(1, t2.images[0][0].lz4); assertEquals(40, t2.images[0][0].decompressed)
        val t3 = Tex.parse(Fixtures.tex(container = "TEXB0003", texW = 2048, texH = 2048, imgW = 1080, imgH = 1920, imageFormat = Tex.IMAGE_JPEG, images = listOf(listOf(Fixtures.Mip(1080, 1920, data)))))
        assertEquals(Tex.IMAGE_JPEG, t3.imageFormat)
        assertEquals(1080, t3.imgW); assertEquals(1920, t3.imgH)
        assertTrue(t3.isPassthrough)
    }

    @Test
    fun texb0004WithVideoAndConditions() {
        val bytes = Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_MP4, videoMp4 = 1, v4Condition = true, images = listOf(listOf(Fixtures.Mip(8, 8, data))))
        val t = Tex.parse(bytes)
        assertTrue(t.isVideo)
        assertEquals(12, t.images[0][0].dataLen)
        assertEquals(bytes.size, t.tailStart)
    }

    @Test
    fun flagsAndTail() {
        val gif = Tex.parse(Fixtures.tex(flags = 2 or Tex.FLAG_GIF, texW = 8, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(8, 8, data)))))
        assertTrue(gif.isAnimated)
        val tail = Tex.parse(Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(8, 8, data))), tail = "TEXS0003".toByteArray()))
        assertTrue(tail.isAnimated)
        val dxt = Tex.parse(Fixtures.tex(format = Tex.FORMAT_DXT1, texW = 8, texH = 8, images = listOf(listOf(Fixtures.Mip(8, 8, data)))))
        assertTrue(dxt.isBlockCompressed)
    }

    @Test
    fun unknownVersionsFail() {
        val ok = Fixtures.tex(texW = 4, texH = 4, images = listOf(listOf(Fixtures.Mip(2, 2, data))))
        for ((from, to) in listOf("TEXB0004" to "TEXB0005", "TEXV0005" to "TEXV0006", "TEXI0001" to "TEXI0002")) {
            val s = String(ok, Charsets.ISO_8859_1).replace(from, to).toByteArray(Charsets.ISO_8859_1)
            try {
                Tex.parse(s)
                fail("$to should fail")
            } catch (e: TexFormatException) {
                assertTrue(e.message!!, e.message!!.contains(to))
            }
        }
        try {
            Tex.parse(ok.copyOf(ok.size - 3))
            fail()
        } catch (e: TexFormatException) {
            assertTrue(e.message!!.contains("out of bounds") || e.message!!.contains("cut short"))
        }
    }

    @Test
    fun materializedHeaderParsesBack() {
        val src = Tex.parse(Fixtures.tex(container = "TEXB0003", flags = 3, unk = 77, texW = 16, texH = 16, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(4, 2, data)))))
        val rgba = ByteArray(4 * 2 * 4) { 5 }
        val out = Tex.materializedHeader(src, 4, 2) + Le.bytes(1) + Tex.mipRecordHeader(2, 1, false, rgba.size, rgba.size) + rgba
        val t = Tex.parse(out)
        assertEquals(0, t.format); assertEquals(3, t.flags); assertEquals(77, t.unk)
        assertEquals(4, t.texW); assertEquals(2, t.texH); assertEquals(4, t.imgW); assertEquals(2, t.imgH)
        assertEquals("TEXB0004", t.container); assertEquals(-1, t.imageFormat); assertEquals(0, t.isVideoMp4)
        assertEquals(2, t.images[0][0].w); assertEquals(1, t.images[0][0].h); assertEquals(rgba.size, t.images[0][0].dataLen)
        assertFalse(t.isPassthrough)
    }

    // Review 2C-L4: a .tex entry without a zero byte is refused after a few bytes, not read to its end.
    @Test
    fun aLongUnterminatedHeaderIsNotReadToTheEnd() {
        val junk = ByteArray(8 * 1024 * 1024) { 'A'.code.toByte() }
        try {
            Tex.parse(junk)
            fail()
        } catch (e: TexFormatException) {
            assertTrue(e.message!!, e.message!!.contains("unknown texture version"))
        }
        val f = java.io.File.createTempFile("junk", ".tex")
        try {
            f.writeBytes(junk)
            var read = 0L
            val raf = object : java.io.RandomAccessFile(f, "r") {
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
            }
            raf.use {
                try {
                    Tex.parse(it, 0, junk.size)
                    fail()
                } catch (e: TexFormatException) {
                    assertTrue(e.message!!, e.message!!.contains("unknown texture version"))
                }
            }
            assertTrue("$read bytes read", read <= 4096)
        } finally {
            f.delete()
        }
        // A video condition longer than the limit is refused too; a normal one still parses.
        val video = Fixtures.tex(texW = 8, texH = 8, imageFormat = Tex.IMAGE_MP4, videoMp4 = 1, v4Condition = true, images = listOf(listOf(Fixtures.Mip(8, 8, data))))
        assertTrue(Tex.parse(video).isVideo)
        val s = String(video, Charsets.ISO_8859_1)
        val long = s.replaceFirst("{}", "{" + " ".repeat(100_000) + "}").toByteArray(Charsets.ISO_8859_1)
        try {
            Tex.parse(long)
            fail()
        } catch (e: TexFormatException) {
            assertTrue(e.message!!, e.message!!.contains("condition"))
        }
    }
}
