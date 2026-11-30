package io.github.berusella.wesearch.convert

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import weworkshop.mpkg.DecodedImage
import weworkshop.mpkg.ImageDecoder
import weworkshop.mpkg.Size
import java.io.IOException

/**
 * [ImageDecoder] with BitmapFactory: ARGB_8888, not premultiplied (so a half-transparent pixel
 * keeps its exact colour), size read first with inJustDecodeBounds. The decoded bitmap lives in
 * native memory; rows are copied out one at a time and turned from ARGB ints into R, G, B, A bytes.
 *
 * PNG decodes to the same values as ImageIO on the desktop. JPEG decoders differ (libjpeg-turbo
 * here, Java's own on the desktop), so a JPEG texture can differ by a few levels per channel from
 * what the desktop tool makes; everything else in the package is the same.
 */
class AndroidImageDecoder : ImageDecoder {
    override fun bounds(data: ByteArray, off: Int, len: Int): Size? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, off, len, o)
        return if (o.outWidth > 0 && o.outHeight > 0) Size(o.outWidth, o.outHeight) else null
    }

    override fun decode(data: ByteArray, off: Int, len: Int): DecodedImage {
        val o = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
            inScaled = false
            inMutable = false
        }
        val bmp = BitmapFactory.decodeByteArray(data, off, len, o) ?: throw IOException("BitmapFactory could not decode the embedded image")
        if (bmp.config != Bitmap.Config.ARGB_8888) {
            // e.g. a 16-bit PNG decoded to RGBA_F16: an 8-bit copy (getPixels unpremultiplies either way)
            val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
            bmp.recycle()
            if (copy == null) throw IOException("could not convert the decoded image to 8 bits per channel")
            return BitmapRows(copy)
        }
        return BitmapRows(bmp)
    }
}

/** Rows of a [Bitmap] as straight-alpha RGBA bytes. */
private class BitmapRows(private val bmp: Bitmap) : DecodedImage {
    override val width: Int = bmp.width
    override val height: Int = bmp.height
    private val row = IntArray(width)

    override fun readRow(y: Int, count: Int, dst: ByteArray, dstOff: Int) {
        // getPixels returns non-premultiplied ARGB (sRGB) whatever the bitmap stores.
        bmp.getPixels(row, 0, width, 0, y, count, 1)
        var o = dstOff
        for (x in 0 until count) {
            val c = row[x]
            dst[o] = (c ushr 16).toByte()
            dst[o + 1] = (c ushr 8).toByte()
            dst[o + 2] = c.toByte()
            dst[o + 3] = (c ushr 24).toByte()
            o += 4
        }
    }

    override fun close() = bmp.recycle()
}
