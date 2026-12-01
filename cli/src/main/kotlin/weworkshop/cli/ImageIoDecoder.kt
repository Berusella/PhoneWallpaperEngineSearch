package weworkshop.cli

import weworkshop.mpkg.DecodedImage
import weworkshop.mpkg.ImageDecoder
import weworkshop.mpkg.Size
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.awt.image.ComponentColorModel
import java.awt.image.DataBufferByte
import java.io.ByteArrayInputStream
import java.io.IOException
import javax.imageio.ImageIO

/**
 * [ImageDecoder] on the JVM with ImageIO: the decoder the experiment's Converter.java used, with
 * its exact pixel paths, so `cli convert` reproduces the files tested on the phone byte for byte.
 * (A copy lives in mpkg-core's tests; mpkg-core itself stays free of java.awt for Android.)
 */
class ImageIoDecoder : ImageDecoder {
    override fun bounds(data: ByteArray, off: Int, len: Int): Size? {
        val iis = ImageIO.createImageInputStream(ByteArrayInputStream(data, off, len)) ?: return null
        iis.use {
            val readers = ImageIO.getImageReaders(iis)
            if (!readers.hasNext()) return null
            val r = readers.next()
            try {
                r.setInput(iis, true, true)
                return Size(r.getWidth(0), r.getHeight(0))
            } finally {
                r.dispose()
            }
        }
    }

    override fun decode(data: ByteArray, off: Int, len: Int): DecodedImage {
        val bi = ImageIO.read(ByteArrayInputStream(data, off, len)) ?: throw IOException("ImageIO could not decode the embedded image")
        return BufferedImageRows(bi)
    }
}

/** Rows of a [BufferedImage] as straight-alpha RGBA bytes (Converter.decodeImage's three paths). */
class BufferedImageRows(private val bi: BufferedImage) : DecodedImage {
    override val width: Int = bi.width
    override val height: Int = bi.height
    private val row = IntArray(width)
    private val gray: Boolean = bi.colorModel.let { cm ->
        cm is ComponentColorModel && cm.colorSpace.type == ColorSpace.TYPE_GRAY && !cm.isAlphaPremultiplied &&
            bi.raster.numBands in 1..2 && cm.getComponentSize(0) in 1..16
    }
    private val bits: Int = bi.colorModel.getComponentSize(0)

    /** A [bits]-bit sample as 0..255 (16-bit: the high byte). */
    private fun to8(v: Int): Int = when {
        bits == 8 -> v
        bits > 8 -> v ushr (bits - 8)
        else -> v * 255 / ((1 shl bits) - 1)
    }

    override fun readRow(y: Int, count: Int, dst: ByteArray, dstOff: Int) {
        val type = bi.type
        if (type == BufferedImage.TYPE_4BYTE_ABGR && !bi.isAlphaPremultiplied) {
            // PNG RGBA8: raster bytes are A, B, G, R per pixel.
            val d = (bi.raster.dataBuffer as DataBufferByte).data
            var s = y * width * 4
            var o = dstOff
            repeat(count) {
                dst[o] = d[s + 3]; dst[o + 1] = d[s + 2]; dst[o + 2] = d[s + 1]; dst[o + 3] = d[s]
                s += 4; o += 4
            }
        } else if (type == BufferedImage.TYPE_3BYTE_BGR) {
            // JPEG, PNG RGB8: B, G, R per pixel, alpha 255.
            val d = (bi.raster.dataBuffer as DataBufferByte).data
            var s = y * width * 3
            var o = dstOff
            repeat(count) {
                dst[o] = d[s + 2]; dst[o + 1] = d[s + 1]; dst[o + 2] = d[s]; dst[o + 3] = 255.toByte()
                s += 3; o += 4
            }
        } else if (gray) {
            // Gray (and gray + alpha) PNG and JPEG: the samples as they are. getRGB would treat the
            // gray as linear and brighten it (128 became 188); BitmapFactory in the app doesn't.
            val r = bi.raster
            val bands = r.numBands
            val px = r.getPixels(0, y, count, 1, null as IntArray?)
            var o = dstOff
            for (x in 0 until count) {
                val g = to8(px[x * bands]).toByte()
                dst[o] = g; dst[o + 1] = g; dst[o + 2] = g
                dst[o + 3] = (if (bands == 2) to8(px[x * bands + 1]) else 255).toByte()
                o += 4
            }
        } else {
            // Anything else: getRGB gives non-premultiplied sRGB ARGB.
            bi.getRGB(0, y, count, 1, row, 0, count)
            var o = dstOff
            for (x in 0 until count) {
                val c = row[x]
                dst[o] = (c ushr 16).toByte(); dst[o + 1] = (c ushr 8).toByte(); dst[o + 2] = c.toByte(); dst[o + 3] = (c ushr 24).toByte()
                o += 4
            }
        }
    }

    override fun close() = bi.flush()
}
