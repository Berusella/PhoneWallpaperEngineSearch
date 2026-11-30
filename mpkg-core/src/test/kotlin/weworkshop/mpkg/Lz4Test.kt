package weworkshop.mpkg

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

class Lz4Test {
    private fun roundTrip(b: ByteArray) {
        val c = Lz4.compress(b)
        assertTrue(c.length <= Lz4.bound(b.size))
        assertArrayEquals(b, Lz4.decompress(c.bytes, 0, c.length, b.size))
        assertTrue(Lz4.decodesTo(c.bytes, c.length, b, b.size))
    }

    @Test
    fun tinyInputs() {
        for (n in 0..40) roundTrip(ByteArray(n) { (it % 3).toByte() })
        for (n in 0..40) roundTrip(ByteArray(n) { 0 })
    }

    @Test
    fun incompressibleData() {
        val b = ByteArray(200_000).also { Random(1).nextBytes(it) }
        val c = Lz4.compress(b)
        assertTrue("random data must not shrink much", c.length >= b.size)
        roundTrip(b)
    }

    @Test
    fun compressibleImageLikeData() {
        val b = ByteArray(512 * 512 * 4) { i -> if (i % 4 == 3) -1 else ((i / 4 / 512) and 0xff).toByte() }
        val c = Lz4.compress(b)
        assertTrue(c.length < b.size / 10)
        roundTrip(b)
    }

    @Test
    fun longLiteralAndMatchRuns() {
        val r = Random(7)
        val b = ByteArray(70_000)
        r.nextBytes(b)
        for (i in 20_000 until 40_000) b[i] = 42
        System.arraycopy(b, 0, b, 50_000, 15_000)
        roundTrip(b)
    }

    @Test
    fun badInputIsRefused() {
        val b = ByteArray(1000) { (it % 10).toByte() }
        val c = Lz4.compress(b)
        val other = b.copyOf().also { it[500] = 99 }
        assertFalse(Lz4.decodesTo(c.bytes, c.length, other, other.size))
        assertFalse(Lz4.decodesTo(c.bytes, c.length, b, b.size - 1))
        try {
            Lz4.decompress(c.bytes, 0, c.length, b.size + 5)
            fail()
        } catch (e: IllegalStateException) {
            // size mismatch
        }
        try {
            Lz4.decompress(byteArrayOf(0x0f, 1, 0), 0, 3, 100) // a match before any literal
            fail()
        } catch (e: IllegalStateException) {
            // bad offset
        }
        try {
            Lz4.decompress(c.bytes, 0, c.length / 2, b.size)
            fail()
        } catch (e: IllegalStateException) {
            // cut short
        }
    }
}
