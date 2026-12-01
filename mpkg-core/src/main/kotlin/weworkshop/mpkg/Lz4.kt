package weworkshop.mpkg

/**
 * LZ4 raw block format (no frame header), as Wallpaper Engine stores mips with isLZ4 = 1.
 *
 * A block is a sequence of: token (high nibble literal length, low nibble matchLength - 4),
 * [literal length extension bytes, 255 means more], literals, u16 LE offset, [match length
 * extension bytes]. End rules of the spec: the last 5 bytes are literals and the last match starts
 * at least 12 bytes before the end.
 *
 * The compressor is a greedy single-hash one, ported from the experiment's Converter.java so the
 * output is byte-identical to the files tested on the phone. Plain Kotlin, no native code.
 */
object Lz4 {
    /** A compressed block: the first [length] bytes of [bytes]. */
    class Block(val bytes: ByteArray, val length: Int)

    /** Worst case of [compress] for [n] input bytes. */
    fun bound(n: Int): Int {
        val b = n.toLong() + n / 255 + 16
        require(b <= Int.MAX_VALUE) { "too large for one LZ4 block" }
        return b.toInt()
    }

    fun compress(src: ByteArray, n: Int = src.size): Block {
        val dst = ByteArray(bound(n))
        var dp = 0
        var anchor = 0
        var ip = 0
        val table = IntArray(1 shl 16) { -1 }
        val mflimit = n - 12
        val matchLimit = n - 5
        while (ip < mflimit) {
            val seq = i32(src, ip)
            val h = (seq * -1640531535) ushr 16
            val ref = table[h]
            table[h] = ip
            if (ref < 0 || ip - ref > 65535 || i32(src, ref) != seq) {
                ip++
                continue
            }
            var len = 4
            while (ip + len < matchLimit && src[ref + len] == src[ip + len]) len++
            dp = emitSequence(src, anchor, ip - anchor, dst, dp, ip - ref, len)
            ip += len
            anchor = ip
        }
        // the last literals
        val lit = n - anchor
        dst[dp++] = (minOf(lit, 15) shl 4).toByte()
        if (lit >= 15) dp = writeLength(dst, dp, lit - 15)
        System.arraycopy(src, anchor, dst, dp, lit)
        dp += lit
        return Block(dst, dp)
    }

    private fun emitSequence(src: ByteArray, litStart: Int, lit: Int, dst: ByteArray, dp0: Int, offset: Int, matchLen: Int): Int {
        var dp = dp0
        val ml = matchLen - 4
        dst[dp++] = ((minOf(lit, 15) shl 4) or minOf(ml, 15)).toByte()
        if (lit >= 15) dp = writeLength(dst, dp, lit - 15)
        System.arraycopy(src, litStart, dst, dp, lit)
        dp += lit
        dst[dp++] = offset.toByte()
        dst[dp++] = (offset ushr 8).toByte()
        if (ml >= 15) dp = writeLength(dst, dp, ml - 15)
        return dp
    }

    private fun writeLength(dst: ByteArray, dp0: Int, rest: Int): Int {
        var dp = dp0
        var l = rest
        while (l >= 255) {
            dst[dp++] = 255.toByte()
            l -= 255
        }
        dst[dp++] = l.toByte()
        return dp
    }

    private fun i32(b: ByteArray, p: Int): Int = Le.i32(b, p)

    /**
     * The most [len] compressed bytes can decode to: every length byte of 255 adds at most 255
     * bytes of output, so a block never expands by more than about 255 times.
     */
    fun maxOutput(len: Int): Long = len.toLong() * 255 + 64

    /** Decodes [len] bytes of [src] from [off] into exactly [outLen] bytes; throws on malformed input. */
    fun decompress(src: ByteArray, off: Int, len: Int, outLen: Int): ByteArray {
        require(outLen >= 0) { "bad LZ4 size" }
        // The size comes from the file: refuse one that [len] bytes can't produce before allocating it.
        require(outLen <= maxOutput(len)) { "LZ4 size $outLen is more than $len bytes can hold" }
        val d = ByteArray(outLen)
        val end = off + len
        var sp = off
        var dp = 0
        try {
            while (sp < end) {
                val token = src[sp++].toInt() and 0xff
                var lit = token ushr 4
                if (lit == 15) {
                    var b: Int
                    do {
                        b = src[sp++].toInt() and 0xff
                        lit += b
                    } while (b == 255)
                }
                if (lit < 0 || lit > end - sp || lit > outLen - dp) throw IllegalStateException("LZ4 literals out of bounds")
                System.arraycopy(src, sp, d, dp, lit)
                sp += lit
                dp += lit
                if (sp >= end) break
                val o = (src[sp].toInt() and 0xff) or ((src[sp + 1].toInt() and 0xff) shl 8)
                sp += 2
                var ml = token and 15
                if (ml == 15) {
                    var b: Int
                    do {
                        b = src[sp++].toInt() and 0xff
                        ml += b
                    } while (b == 255)
                }
                ml += 4
                if (o == 0 || o > dp) throw IllegalStateException("bad LZ4 offset")
                if (ml < 0 || ml > outLen - dp) throw IllegalStateException("LZ4 match out of bounds")
                for (i in 0 until ml) {
                    d[dp] = d[dp - o]
                    dp++
                }
            }
        } catch (e: IndexOutOfBoundsException) {
            throw IllegalStateException("LZ4 data is cut short")
        }
        if (dp != outLen) throw IllegalStateException("LZ4 size mismatch $dp != $outLen")
        return d
    }

    /**
     * True when the first [clen] bytes of [c] decode to exactly the first [rawLen] bytes of
     * [raw]. Needs no output buffer: whatever was decoded so far equals [raw], so a match is
     * checked against [raw] itself. The converter's self-check of its own compressor output.
     */
    fun decodesTo(c: ByteArray, clen: Int, raw: ByteArray, rawLen: Int): Boolean {
        var sp = 0
        var dp = 0
        try {
            while (sp < clen) {
                val token = c[sp++].toInt() and 0xff
                var lit = token ushr 4
                if (lit == 15) {
                    var b: Int
                    do {
                        b = c[sp++].toInt() and 0xff
                        lit += b
                    } while (b == 255)
                }
                if (sp + lit > clen || dp + lit > rawLen) return false
                for (i in 0 until lit) if (c[sp + i] != raw[dp + i]) return false
                sp += lit
                dp += lit
                if (sp >= clen) break
                val o = (c[sp].toInt() and 0xff) or ((c[sp + 1].toInt() and 0xff) shl 8)
                sp += 2
                var ml = token and 15
                if (ml == 15) {
                    var b: Int
                    do {
                        b = c[sp++].toInt() and 0xff
                        ml += b
                    } while (b == 255)
                }
                ml += 4
                if (o == 0 || o > dp || dp + ml > rawLen) return false
                for (i in 0 until ml) if (raw[dp + i] != raw[dp - o + i]) return false
                dp += ml
            }
        } catch (e: IndexOutOfBoundsException) {
            return false
        }
        return dp == rawLen
    }
}
