package weworkshop.mpkg

/*
 * DXT1 / DXT3 / DXT5 (BC1 / BC2 / BC3) block decoding to straight-alpha RGBA8.
 *
 * The phone's GPU driver (Adreno 512) offers no S3TC/DXT texture format, so the converter decodes
 * these textures to raw RGBA, the same shape it writes for embedded PNG and JPEG images. The block
 * layout and the colour arithmetic follow ChEnLeo-7/WallHub2.0-For-Android TexMobileConverter.kt
 * (decodeDxt, decodeDxtColors, decodeDxt3Alpha, decodeDxt5Alpha; MIT, Copyright (c) 2026
 * CHENLEO_7) via the phone-tested experiment Converter2.java, so the bytes are identical to the
 * files that worked on the phone:
 *   DXT1  8 bytes per 4x4 block: c0, c1 (RGB565), 32 bits of 2-bit indices; c0 <= c1 gives three
 *         colours and transparent black
 *   DXT3 16 bytes: 64 bits of 4-bit alpha (row by row, low nibble first), then a 4-colour block
 *   DXT5 16 bytes: a0, a1, 48 bits of 3-bit alpha indices, then a 4-colour block
 * 565 -> 888 by bit replication; the in-between colours with integer division (truncating).
 *
 * Memory: [DxtImage] decodes one row of blocks (4 pixel rows) at a time when a row is asked for,
 * so neither a reduction nor a crop needs the whole decoded picture in memory.
 */
object Dxt {
    /** Bytes per 4x4 block for a TEX format, or 0 when the format is not DXT1/3/5. */
    fun blockBytes(format: Int): Int = when (format) {
        Tex.FORMAT_DXT1 -> 8
        Tex.FORMAT_DXT3, Tex.FORMAT_DXT5 -> 16
        else -> 0
    }

    /** The payload size a [w] x [h] image needs in [format] (0 for other formats). */
    fun payloadBytes(format: Int, w: Int, h: Int): Long = blockBytes(format).toLong() * ((w + 3) / 4) * ((h + 3) / 4)

    fun name(format: Int): String = when (format) {
        Tex.FORMAT_DXT1 -> "DXT1"
        Tex.FORMAT_DXT3 -> "DXT3"
        Tex.FORMAT_DXT5 -> "DXT5"
        else -> "fmt$format"
    }

    private fun exp5(v: Int) = (v shl 3) or (v shr 2)
    private fun exp6(v: Int) = (v shl 2) or (v shr 4)

    /**
     * Decodes the block row [by] of a [w] x [h] image in [d] (from [off]) into [out]: 4 pixel rows
     * of [w] pixels each (rows past the image's bottom are left as they are).
     */
    fun decodeBlockRow(d: ByteArray, off: Int, w: Int, h: Int, format: Int, by: Int, out: ByteArray) {
        val dxt1 = format == Tex.FORMAT_DXT1
        val block = blockBytes(format)
        require(block > 0) { "not a DXT format: $format" }
        val bw = (w + 3) / 4
        val r = IntArray(4)
        val g = IntArray(4)
        val b = IntArray(4)
        val a = IntArray(4)
        val alpha = IntArray(16)
        val pal = IntArray(8)
        var o = off + by * bw * block
        for (bx in 0 until bw) {
            val co = if (dxt1) o else o + 8
            val c0 = (d[co].toInt() and 0xff) or ((d[co + 1].toInt() and 0xff) shl 8)
            val c1 = (d[co + 2].toInt() and 0xff) or ((d[co + 3].toInt() and 0xff) shl 8)
            a[0] = 255; a[1] = 255; a[2] = 255; a[3] = 255
            r[0] = exp5(c0 shr 11); g[0] = exp6((c0 shr 5) and 63); b[0] = exp5(c0 and 31)
            r[1] = exp5(c1 shr 11); g[1] = exp6((c1 shr 5) and 63); b[1] = exp5(c1 and 31)
            if (!dxt1 || c0 > c1) {
                r[2] = (2 * r[0] + r[1]) / 3; g[2] = (2 * g[0] + g[1]) / 3; b[2] = (2 * b[0] + b[1]) / 3
                r[3] = (r[0] + 2 * r[1]) / 3; g[3] = (g[0] + 2 * g[1]) / 3; b[3] = (b[0] + 2 * b[1]) / 3
            } else {
                r[2] = (r[0] + r[1]) / 2; g[2] = (g[0] + g[1]) / 2; b[2] = (b[0] + b[1]) / 2
                r[3] = 0; g[3] = 0; b[3] = 0; a[3] = 0 // DXT1 punch-through: transparent black
            }
            val idx = (d[co + 4].toInt() and 0xff) or ((d[co + 5].toInt() and 0xff) shl 8) or
                ((d[co + 6].toInt() and 0xff) shl 16) or ((d[co + 7].toInt() and 0xff) shl 24)
            if (format == Tex.FORMAT_DXT3) {
                for (i in 0 until 16) alpha[i] = ((d[o + i / 2].toInt() shr ((i and 1) * 4)) and 15) * 17
            } else if (format == Tex.FORMAT_DXT5) {
                val a0 = d[o].toInt() and 0xff
                val a1 = d[o + 1].toInt() and 0xff
                pal[0] = a0; pal[1] = a1
                if (a0 > a1) {
                    for (i in 1..6) pal[i + 1] = ((7 - i) * a0 + i * a1) / 7
                } else {
                    for (i in 1..4) pal[i + 1] = ((5 - i) * a0 + i * a1) / 5
                    pal[6] = 0; pal[7] = 255
                }
                var bits = 0L
                for (i in 0 until 6) bits = bits or ((d[o + 2 + i].toLong() and 0xff) shl (8 * i))
                for (i in 0 until 16) alpha[i] = pal[((bits shr (3 * i)) and 7).toInt()]
            }
            for (i in 0 until 16) {
                val x = bx * 4 + (i and 3)
                val yy = i shr 2
                if (x >= w || by * 4 + yy >= h) continue
                val k = (idx ushr (2 * i)) and 3
                val p = (yy * w + x) * 4
                out[p] = r[k].toByte()
                out[p + 1] = g[k].toByte()
                out[p + 2] = b[k].toByte()
                out[p + 3] = (if (dxt1) a[k] else alpha[i]).toByte()
            }
            o += block
        }
    }

    /** The whole image at once (tests and small images). */
    fun decode(d: ByteArray, w: Int, h: Int, format: Int): Rgba {
        val img = DxtImage(d, 0, w, h, format)
        return Rgba(w, h, Pixels.readAll(img, w, h))
    }
}

/**
 * A DXT image read a row at a time: the block row that holds the asked row is decoded into a
 * 4-row strip and kept until a row of another block row is asked for. Rows are usually asked for
 * top to bottom (copy and area reduction both do), so each block row is decoded once.
 */
class DxtImage(private val data: ByteArray, private val off: Int, override val width: Int, override val height: Int, private val format: Int) : DecodedImage {
    private val strip = ByteArray(Pixels.rgbaBytes(width, 4))
    private var stripRow = -1

    init {
        val need = Dxt.payloadBytes(format, width, height)
        require(need > 0 && off >= 0 && off + need <= data.size) { "DXT payload is ${data.size - off} bytes, ${Dxt.name(format)} $width x $height needs $need" }
    }

    override fun readRow(y: Int, count: Int, dst: ByteArray, dstOff: Int) {
        require(y in 0 until height && count <= width) { "row $y out of range" }
        val by = y / 4
        if (by != stripRow) {
            Dxt.decodeBlockRow(data, off, width, height, format, by, strip)
            stripRow = by
        }
        System.arraycopy(strip, (y and 3) * width * 4, dst, dstOff, count * 4)
    }

    override fun close() {}
}
