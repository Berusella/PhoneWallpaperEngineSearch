package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detection from real header bytes, as the detail screen reads them from Coil's disk cache. */
class ImageKindTest {
    /** A real GIF89a with [frames] 1x1 frames (global colour table of 2, one GCE per frame). */
    private fun gif(frames: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("GIF89a".toByteArray())
        out.write(byteArrayOf(1, 0, 1, 0, 0x80.toByte(), 0, 0)) // 1x1, global table of 2 colours
        out.write(byteArrayOf(0, 0, 0, -1, -1, -1)) // black, white
        if (frames > 1) { // NETSCAPE2.0 loop
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
            out.write("NETSCAPE2.0".toByteArray())
            out.write(byteArrayOf(3, 1, 0, 0, 0))
        }
        repeat(frames) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0)) // GCE: 100 ms
            out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0)) // image descriptor
            out.write(byteArrayOf(2, 2, 0x4C, 0x01, 0)) // LZW min 2, one sub-block, end
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun head(b: ByteArray) = b.copyOf(minOf(b.size, ImageKind.HEADER_BYTES))

    @Test
    fun gifFramesAreCounted() {
        assertEquals(1, ImageKind.gifFrames(gif(1), max = 100))
        assertEquals(3, ImageKind.gifFrames(gif(3), max = 100))
        assertEquals(2, ImageKind.gifFrames(gif(5), max = 2)) // stops early
        assertEquals(0, ImageKind.gifFrames(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        // A truncated file still counts what is there.
        val g = gif(3)
        assertEquals(2, ImageKind.gifFrames(g.copyOf(g.size - 20), max = 100)) // the third frame is cut off
    }

    @Test
    fun animatedAndStillGifs() {
        assertEquals(ImageKind.GIF_ANIMATED, ImageKind.sniff(head(gif(3)), ImageKind.gifFrames(gif(3))))
        assertEquals(ImageKind.GIF_STILL, ImageKind.sniff(head(gif(1)), ImageKind.gifFrames(gif(1))))
        // Header only: possibly animated.
        assertTrue(ImageKind.sniff(head(gif(1))).animated)
        assertEquals(ImageKind.GIF_ANIMATED, ImageKind.sniff("GIF87a".toByteArray() + ByteArray(10)))
    }

    @Test
    fun jpegAndPngAreStill() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0x10) + "JFIF".toByteArray()
        assertEquals(ImageKind.JPEG, ImageKind.sniff(jpeg))
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals(ImageKind.PNG, ImageKind.sniff(png))
        assertFalse(ImageKind.sniff(png).animated)
    }

    private fun webp(chunk: String, flags: Int = 0): ByteArray {
        val b = ByteArray(32)
        "RIFF".toByteArray().copyInto(b, 0)
        b[4] = 24
        "WEBP".toByteArray().copyInto(b, 8)
        chunk.toByteArray().copyInto(b, 12)
        b[16] = 10
        b[20] = flags.toByte()
        return b
    }

    @Test
    fun webpAnimationFlag() {
        assertEquals(ImageKind.WEBP_ANIMATED, ImageKind.sniff(webp("VP8X", flags = 0x02 or 0x10)))
        assertEquals(ImageKind.WEBP_STILL, ImageKind.sniff(webp("VP8X", flags = 0x10)))
        assertEquals(ImageKind.WEBP_STILL, ImageKind.sniff(webp("VP8 ")))
        assertEquals(ImageKind.WEBP_STILL, ImageKind.sniff(webp("VP8L")))
    }

    @Test
    fun shortOrUnknownBytes() {
        assertEquals(ImageKind.UNKNOWN, ImageKind.sniff(ByteArray(0)))
        assertEquals(ImageKind.UNKNOWN, ImageKind.sniff("GIF8".toByteArray()))
        assertEquals(ImageKind.UNKNOWN, ImageKind.sniff("<html>".toByteArray()))
    }

    @Test
    fun stillPreviewLineOnlyForSceneAndVideo() {
        assertTrue(DetailText.saysStillPreview("Video"))
        assertTrue(DetailText.saysStillPreview("Scene"))
        assertFalse(DetailText.saysStillPreview("Web"))
        assertFalse(DetailText.saysStillPreview(null))
    }

    // ---- review D-L5: the detail screen streams a GIF instead of reading it whole ------------

    private fun stream(b: ByteArray) = java.io.ByteArrayInputStream(b)

    @Test
    fun streamedGifFramesMatchTheWholeFileWalk() {
        for (n in listOf(1, 2, 3, 5)) {
            assertEquals("frames $n", ImageKind.gifFrames(gif(n), max = 2), ImageKind.gifFrames(stream(gif(n)), max = 2))
            assertEquals("frames $n", ImageKind.gifFrames(gif(n), max = 100), ImageKind.gifFrames(stream(gif(n)), max = 100))
        }
        val g = gif(3)
        assertEquals(2, ImageKind.gifFrames(stream(g.copyOf(g.size - 20)), max = 100))
        assertEquals(0, ImageKind.gifFrames(stream(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))))
        assertEquals(0, ImageKind.gifFrames(stream(ByteArray(0))))
    }

    @Test
    fun streamingStopsAtTheSecondFrameWithoutReadingTheRest() {
        // Two frames, the first with 4 MB of image data, then 50 MB nobody needs to read.
        val big = java.io.ByteArrayOutputStream()
        val one = gif(2)
        val headerEnd = 13 + 6 + 19 // header and colour table, NETSCAPE loop block
        big.write(one, 0, headerEnd)
        big.write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2))
        val block = ByteArray(256).also { it[0] = 255.toByte() }
        repeat(4 * 1024 * 1024 / 255) { big.write(block) }
        big.write(0)
        big.write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 0))
        val bytes = big.toByteArray()
        var read = 0L
        val counting = object : java.io.FilterInputStream(stream(bytes)) {
            override fun read(): Int = super.read().also { if (it >= 0) read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
        }
        assertEquals(2, ImageKind.gifFrames(counting, max = 2))
        // Only block lengths and headers are read; the data itself is skipped.
        assertTrue("read $read bytes", read < 64 * 1024)
    }
}
