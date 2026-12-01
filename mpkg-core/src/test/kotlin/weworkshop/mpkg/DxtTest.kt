package weworkshop.mpkg

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DxtTest {
    /** Converter2.java decodeDxt, verbatim in Kotlin (the whole image at once): the strip decoder must give the same bytes. */
    private fun reference(d: ByteArray, w: Int, h: Int, format: Int): ByteArray {
        val dxt1 = format == 7
        val block = if (dxt1) 8 else 16
        val bw = (w + 3) / 4
        val bh = (h + 3) / 4
        val px = ByteArray(w * h * 4)
        val alpha = IntArray(16)
        var off = 0
        for (by in 0 until bh) {
            for (bx in 0 until bw) {
                val co = if (dxt1) off else off + 8
                val c0 = (d[co].toInt() and 0xff) or ((d[co + 1].toInt() and 0xff) shl 8)
                val c1 = (d[co + 2].toInt() and 0xff) or ((d[co + 3].toInt() and 0xff) shl 8)
                val r = IntArray(4); val g = IntArray(4); val b = IntArray(4); val a = intArrayOf(255, 255, 255, 255)
                fun e5(v: Int) = (v shl 3) or (v shr 2)
                fun e6(v: Int) = (v shl 2) or (v shr 4)
                r[0] = e5(c0 shr 11); g[0] = e6((c0 shr 5) and 63); b[0] = e5(c0 and 31)
                r[1] = e5(c1 shr 11); g[1] = e6((c1 shr 5) and 63); b[1] = e5(c1 and 31)
                if (!dxt1 || c0 > c1) {
                    r[2] = (2 * r[0] + r[1]) / 3; g[2] = (2 * g[0] + g[1]) / 3; b[2] = (2 * b[0] + b[1]) / 3
                    r[3] = (r[0] + 2 * r[1]) / 3; g[3] = (g[0] + 2 * g[1]) / 3; b[3] = (b[0] + 2 * b[1]) / 3
                } else {
                    r[2] = (r[0] + r[1]) / 2; g[2] = (g[0] + g[1]) / 2; b[2] = (b[0] + b[1]) / 2
                    r[3] = 0; g[3] = 0; b[3] = 0; a[3] = 0
                }
                val idx = (d[co + 4].toInt() and 0xff) or ((d[co + 5].toInt() and 0xff) shl 8) or ((d[co + 6].toInt() and 0xff) shl 16) or ((d[co + 7].toInt() and 0xff) shl 24)
                if (format == 6) {
                    for (i in 0 until 16) alpha[i] = ((d[off + i / 2].toInt() shr ((i and 1) * 4)) and 15) * 17
                } else if (format == 4) {
                    val a0 = d[off].toInt() and 0xff
                    val a1 = d[off + 1].toInt() and 0xff
                    val pal = IntArray(8)
                    pal[0] = a0; pal[1] = a1
                    if (a0 > a1) for (i in 1..6) pal[i + 1] = ((7 - i) * a0 + i * a1) / 7 else { for (i in 1..4) pal[i + 1] = ((5 - i) * a0 + i * a1) / 5; pal[6] = 0; pal[7] = 255 }
                    var bits = 0L
                    for (i in 0 until 6) bits = bits or ((d[off + 2 + i].toLong() and 0xff) shl (8 * i))
                    for (i in 0 until 16) alpha[i] = pal[((bits shr (3 * i)) and 7).toInt()]
                }
                for (i in 0 until 16) {
                    val x = bx * 4 + (i and 3)
                    val y = by * 4 + (i shr 2)
                    if (x >= w || y >= h) continue
                    val k = (idx ushr (2 * i)) and 3
                    val o = (y * w + x) * 4
                    px[o] = r[k].toByte(); px[o + 1] = g[k].toByte(); px[o + 2] = b[k].toByte()
                    px[o + 3] = (if (dxt1) a[k] else alpha[i]).toByte()
                }
                off += block
            }
        }
        return px
    }

    private fun px(rgba: ByteArray, w: Int, x: Int, y: Int): List<Int> = (0 until 4).map { rgba[(y * w + x) * 4 + it].toInt() and 0xff }

    @Test
    fun stripDecoderEqualsTheReference() {
        val rnd = java.util.Random(7)
        for (format in listOf(Tex.FORMAT_DXT1, Tex.FORMAT_DXT3, Tex.FORMAT_DXT5)) {
            for ((w, h) in listOf(4 to 4, 8 to 8, 6 to 5, 13 to 9, 1 to 1, 32 to 3)) {
                val d = ByteArray(Dxt.payloadBytes(format, w, h).toInt()).also { rnd.nextBytes(it) }
                assertArrayEquals("${Dxt.name(format)} ${w}x$h", reference(d, w, h, format), Dxt.decode(d, w, h, format).px)
            }
        }
    }

    @Test
    fun dxt1Colours() {
        // c0 red, c1 blue (c0 > c1: four colours); indices 0,1,2,3 on the first row, then all 0
        val block = byteArrayOf(0x00, 0xF8.toByte(), 0x1F, 0x00, 0b11_10_01_00.toByte(), 0, 0, 0)
        val img = Dxt.decode(block, 4, 4, Tex.FORMAT_DXT1).px
        assertEquals(listOf(255, 0, 0, 255), px(img, 4, 0, 0))
        assertEquals(listOf(0, 0, 255, 255), px(img, 4, 1, 0))
        assertEquals(listOf(170, 0, 85, 255), px(img, 4, 2, 0))
        assertEquals(listOf(85, 0, 170, 255), px(img, 4, 3, 0))
        assertEquals(listOf(255, 0, 0, 255), px(img, 4, 3, 3))
        // c0 <= c1: three colours and transparent black
        val punch = byteArrayOf(0x1F, 0x00, 0x00, 0xF8.toByte(), 0b11_10_01_00.toByte(), 0, 0, 0)
        val p = Dxt.decode(punch, 4, 4, Tex.FORMAT_DXT1).px
        assertEquals(listOf(127, 0, 127, 255), px(p, 4, 2, 0))
        assertEquals(listOf(0, 0, 0, 0), px(p, 4, 3, 0))
    }

    @Test
    fun dxt3And5Alpha() {
        val colour = byteArrayOf(0xE0.toByte(), 0x07, 0xE0.toByte(), 0x07, 0, 0, 0, 0) // green, index 0 everywhere
        // DXT3: 4-bit alpha, low nibble first: pixel 0 = 0x3 (51), pixel 1 = 0xF (255)
        val d3 = byteArrayOf(0xF3.toByte(), 0, 0, 0, 0, 0, 0, 0) + colour
        val i3 = Dxt.decode(d3, 4, 4, Tex.FORMAT_DXT3).px
        assertEquals(listOf(0, 255, 0, 51), px(i3, 4, 0, 0))
        assertEquals(listOf(0, 255, 0, 255), px(i3, 4, 1, 0))
        assertEquals(listOf(0, 255, 0, 0), px(i3, 4, 2, 0))
        // DXT5: a0 = 200 > a1 = 100: 8 levels; pixel 0 index 1 (100), pixel 1 index 2 ((6*200+100)/7 = 185)
        val bits = 1L or (2L shl 3) or (7L shl 6)
        val d5 = byteArrayOf(200.toByte(), 100) + ByteArray(6) { ((bits shr (8 * it)) and 0xff).toByte() } + colour
        val i5 = Dxt.decode(d5, 4, 4, Tex.FORMAT_DXT5).px
        assertEquals(100, px(i5, 4, 0, 0)[3])
        assertEquals(185, px(i5, 4, 1, 0)[3])
        assertEquals(114, px(i5, 4, 2, 0)[3]) // (1*200 + 6*100) / 7
        assertEquals(200, px(i5, 4, 3, 0)[3])
        // a0 <= a1: 6 levels plus 0 and 255
        val bits2 = 6L or (7L shl 3)
        val d5b = byteArrayOf(10, 60) + ByteArray(6) { ((bits2 shr (8 * it)) and 0xff).toByte() } + colour
        val i5b = Dxt.decode(d5b, 4, 4, Tex.FORMAT_DXT5).px
        assertEquals(0, px(i5b, 4, 0, 0)[3])
        assertEquals(255, px(i5b, 4, 1, 0)[3])
        assertEquals(10, px(i5b, 4, 2, 0)[3])
    }

    @Test
    fun rowsCanBeReadAgainAndOutOfOrder() {
        val rnd = java.util.Random(11)
        val d = ByteArray(Dxt.payloadBytes(Tex.FORMAT_DXT5, 9, 10).toInt()).also { rnd.nextBytes(it) }
        val ref = reference(d, 9, 10, Tex.FORMAT_DXT5)
        val img = DxtImage(d, 0, 9, 10, Tex.FORMAT_DXT5)
        val row = ByteArray(9 * 4)
        for (y in listOf(9, 0, 5, 5, 4, 3, 8)) {
            img.readRow(y, 9, row, 0)
            assertArrayEquals("row $y", ref.copyOfRange(y * 36, y * 36 + 36), row)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortDataIsRefused() {
        DxtImage(ByteArray(10), 0, 8, 8, Tex.FORMAT_DXT1)
    }
}
