package weworkshop.mpkg

import java.io.Closeable

data class Size(val width: Int, val height: Int) {
    val longEdge: Int get() = maxOf(width, height)
    override fun toString() = "${width}x$height"
}

/**
 * Decodes the PNG or JPEG embedded in a texture. Implementations: BitmapFactory in the app,
 * ImageIO in the cli and the JVM tests. Pixels come out as straight (not premultiplied) alpha,
 * bytes R, G, B, A, rows top to bottom.
 */
interface ImageDecoder {
    /** The image's size without decoding its pixels; null when this isn't an image the decoder reads. */
    fun bounds(data: ByteArray, off: Int, len: Int): Size?

    /** Decodes the image; throws when it can't. The caller closes the result. */
    fun decode(data: ByteArray, off: Int, len: Int): DecodedImage
}

/**
 * A decoded image read a row at a time, so a reduction never needs the full-size RGBA copy on
 * the Java heap (on Android the decoded bitmap itself lives in native memory).
 */
interface DecodedImage : Closeable {
    val width: Int
    val height: Int

    /** Writes the first [count] pixels of row [y] as RGBA bytes into [dst] at [dstOff]. */
    fun readRow(y: Int, count: Int, dst: ByteArray, dstOff: Int)
}

/** Straight-alpha RGBA8, rows top to bottom, bytes R, G, B, A. */
class Rgba(val w: Int, val h: Int, val px: ByteArray) {
    init {
        require(px.size >= w * h * 4) { "pixel buffer too small" }
    }

    /** As a [DecodedImage] (tests, and the in-memory resize). */
    fun asImage(): DecodedImage = object : DecodedImage {
        override val width get() = w
        override val height get() = h
        override fun readRow(y: Int, count: Int, dst: ByteArray, dstOff: Int) = System.arraycopy(px, y * w * 4, dst, dstOff, count * 4)
        override fun close() {}
    }
}

object Pixels {
    /**
     * Wallpaper Engine's mobile size formula as documented by ReZe20/repkg-Re (MIT): integer
     * divide, then round up to a multiple of 4; never below 4. 3840 / 2 = 1920, 587 / 2 = 293 -> 296.
     */
    fun reduce(size: Int, divisor: Int): Int {
        require(divisor >= 1) { "bad divisor" }
        val divided = size / divisor
        val padded = (divided + 3) and 3.inv()
        return if (padded > 0) padded else 4
    }

    fun reduce(s: Size, divisor: Int): Size = if (divisor == 1) s else Size(reduce(s.width, divisor), reduce(s.height, divisor))

    /** w * h * 4 as an Int; throws for an image too large for one array. */
    fun rgbaBytes(w: Int, h: Int): Int = Math.multiplyExact(Math.multiplyExact(w, h), 4)

    /** The top-left [w] x [h] of [img] as one RGBA array (no resize). */
    fun readAll(img: DecodedImage, w: Int, h: Int, checkCancelled: () -> Unit = {}): ByteArray {
        val out = ByteArray(rgbaBytes(w, h))
        for (y in 0 until h) {
            if (y and 63 == 0) checkCancelled()
            img.readRow(y, w, out, y * w * 4)
        }
        return out
    }

    /**
     * Box ("area average") downscale of the top-left [sw] x [sh] of [src] to [dw] x [dh]: the same
     * integer source-box mapping as WallHub2.0 resizeRgbaAreaAverage and we-mpkg
     * resizeAreaAverage (both MIT), with colour weighted by alpha (the same as averaging
     * premultiplied colour, then un-premultiplying; what repkg-Re's ImageSharp resampler does), so
     * transparent edges get no dark fringe. A fully transparent box keeps the plain average colour.
     * The output stays straight alpha. Byte-identical to the experiment's Converter.resizeArea; it
     * reads only the source rows each output row needs.
     */
    fun resizeArea(src: DecodedImage, sw: Int, sh: Int, dw: Int, dh: Int, checkCancelled: () -> Unit = {}): ByteArray {
        require(dw > 0 && dh > 0 && sw > 0 && sh > 0) { "bad size" }
        val d = ByteArray(rgbaBytes(dw, dh))
        val rowBytes = sw * 4
        var rows = ByteArray(0)
        for (y in 0 until dh) {
            if (y and 15 == 0) checkCancelled()
            val top = (y.toLong() * sh / dh).toInt()
            val bottom = maxOf(top + 1, ((y + 1).toLong() * sh / dh).toInt())
            val n = bottom - top
            if (rows.size < n * rowBytes) rows = ByteArray(n * rowBytes)
            for (k in 0 until n) src.readRow(top + k, sw, rows, k * rowBytes)
            for (x in 0 until dw) {
                val left = (x.toLong() * sw / dw).toInt()
                val right = maxOf(left + 1, ((x + 1).toLong() * sw / dw).toInt())
                var r = 0L
                var g = 0L
                var b = 0L
                var a = 0L
                var rs = 0L
                var gs = 0L
                var bs = 0L
                val count = (right - left) * n
                for (k in 0 until n) {
                    var si = k * rowBytes + left * 4
                    for (sx in left until right) {
                        val pa = rows[si + 3].toInt() and 0xff
                        val pr = rows[si].toInt() and 0xff
                        val pg = rows[si + 1].toInt() and 0xff
                        val pb = rows[si + 2].toInt() and 0xff
                        r += pr.toLong() * pa
                        g += pg.toLong() * pa
                        b += pb.toLong() * pa
                        a += pa
                        rs += pr
                        gs += pg
                        bs += pb
                        si += 4
                    }
                }
                val o = (y * dw + x) * 4
                if (a > 0) {
                    d[o] = ((r + a / 2) / a).toInt().toByte()
                    d[o + 1] = ((g + a / 2) / a).toInt().toByte()
                    d[o + 2] = ((b + a / 2) / a).toInt().toByte()
                } else {
                    d[o] = ((rs + count / 2) / count).toInt().toByte()
                    d[o + 1] = ((gs + count / 2) / count).toInt().toByte()
                    d[o + 2] = ((bs + count / 2) / count).toInt().toByte()
                }
                d[o + 3] = ((a + count / 2) / count).toInt().toByte()
            }
        }
        return d
    }

    fun resizeArea(src: Rgba, dw: Int, dh: Int): Rgba = Rgba(dw, dh, resizeArea(src.asImage(), src.w, src.h, dw, dh))
}
