package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** C-L8: gray PNG and JPEG textures decode to their own values, as BitmapFactory gives them, not brightened. */
class GrayDecodeTest {
    private fun encode(bi: BufferedImage, fmt: String) = ByteArrayOutputStream().also { ImageIO.write(bi, fmt, it) }.toByteArray()

    private fun firstPixel(bytes: ByteArray): List<Int> {
        val img = ImageIoDecoder().decode(bytes, 0, bytes.size)
        val row = ByteArray(img.width * 4)
        img.readRow(0, img.width, row, 0)
        img.close()
        return (0 until 4).map { row[it].toInt() and 0xff }
    }

    @Test
    fun grayPng() {
        val bi = BufferedImage(4, 2, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until 2) for (x in 0 until 4) bi.raster.setSample(x, y, 0, 128)
        assertEquals(listOf(128, 128, 128, 255), firstPixel(encode(bi, "png")))
    }

    @Test
    fun grayJpeg() {
        val bi = BufferedImage(8, 8, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until 8) for (x in 0 until 8) bi.raster.setSample(x, y, 0, 128)
        val px = firstPixel(encode(bi, "jpg"))
        // JPEG may move a flat gray by a level or so, never to 188.
        for (c in px.take(3)) assertEquals(128.0, c.toDouble(), 2.0)
        assertEquals(255, px[3])
    }

    @Test
    fun sixteenBitGrayTakesTheHighByte() {
        val bi = BufferedImage(2, 2, BufferedImage.TYPE_USHORT_GRAY)
        for (y in 0 until 2) for (x in 0 until 2) bi.raster.setSample(x, y, 0, 0x8040)
        assertEquals(listOf(0x80, 0x80, 0x80, 255), firstPixel(encode(bi, "png")))
    }

    @Test
    fun colourPngIsUnchanged() {
        val png = Fixtures.png(4, 2, Fixtures::pattern)
        val c = Fixtures.pattern(0, 0)
        assertEquals(listOf((c ushr 16) and 0xff, (c ushr 8) and 0xff, c and 0xff, c ushr 24), firstPixel(png))
    }
}
