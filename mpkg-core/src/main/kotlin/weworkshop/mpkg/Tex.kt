package weworkshop.mpkg

import java.io.RandomAccessFile

/*
 * Wallpaper Engine TEX files (community reverse engineering, not an official format; layouts as in
 * MacroCN/we-mpkg src/tex.js and ReZe20/repkg-Re, both MIT, via the experiment's Converter.java):
 *
 *   "TEXV0005\0" "TEXI0001\0"
 *   7 x i32: format, flags, textureWidth, textureHeight, imageWidth, imageHeight, unk
 *     format: 0 RGBA8888, 4 DXT5, 5 ETC2_RGBA8, 6 DXT3, 7 DXT1, 8 RG88, 9 R8
 *     flags:  1 NoInterpolation, 2 ClampUVs, 4 IsGif, 32 IsVideoTexture
 *   "TEXB000x\0" i32 imageCount
 *     TEXB0003: + i32 imageFormat (FreeImage: -1 unknown/raw, 2 JPEG, 13 PNG, 25 GIF, 35 MP4)
 *     TEXB0004: + i32 imageFormat, i32 isVideoMp4
 *   imageCount x { i32 mipCount, mipCount x mip }
 *     mip TEXB0001:              i32 w, i32 h, i32 size, bytes
 *     mip TEXB0002/3/4 (no mp4): i32 w, i32 h, i32 isLZ4, i32 decompressedSize, i32 size, bytes
 *     mip TEXB0004 + mp4:        i32 1, i32 2, cstring conditionJson, i32 1, then as TEXB0002
 *   anything after the images (the GIF frame table "TEXS000x") is a tail.
 */

class TexMip(val w: Int, val h: Int, val lz4: Int, val decompressed: Int, val dataOff: Int, val dataLen: Int)

class TexInfo(
    val format: Int,
    val flags: Int,
    val texW: Int,
    val texH: Int,
    val imgW: Int,
    val imgH: Int,
    val unk: Int,
    val container: String,
    val imageFormat: Int,
    val isVideoMp4: Int,
    val images: List<List<TexMip>>,
    val tailStart: Int,
    val totalSize: Int,
    /** The bytes after the images begin with a GIF frame table ("TEXS"). */
    val hasFrameTable: Boolean = false,
) {
    val isVideo: Boolean get() = (flags and Tex.FLAG_VIDEO) != 0 || isVideoMp4 == 1 || imageFormat == Tex.IMAGE_MP4

    /**
     * A GIF texture (flag, an embedded GIF, or a frame table after the images). The frame table
     * holds positions in the sprite sheet, so these are never resized here. Other bytes after the
     * images (padding) don't make a texture animated.
     */
    val isAnimated: Boolean get() = (flags and Tex.FLAG_GIF) != 0 || imageFormat == Tex.IMAGE_GIF || hasFrameTable

    /** Each mip is an embedded PNG or JPEG ("passthrough"): the kind that is decoded to RGBA. */
    val isPassthrough: Boolean get() = imageFormat != -1 && images.isNotEmpty()

    /** DXT1/3/5 block compression. */
    val isBlockCompressed: Boolean get() = format == Tex.FORMAT_DXT5 || format == Tex.FORMAT_DXT3 || format == Tex.FORMAT_DXT1
}

/** A texture this code can't read: the conversion stops instead of writing a broken file. */
class TexFormatException(message: String) : Exception(message)

object Tex {
    const val FLAG_GIF = 4
    const val FLAG_VIDEO = 32
    const val FORMAT_RGBA8888 = 0
    const val FORMAT_DXT5 = 4
    const val FORMAT_DXT3 = 6
    const val FORMAT_DXT1 = 7
    const val IMAGE_JPEG = 2
    const val IMAGE_PNG = 13
    const val IMAGE_GIF = 25
    const val IMAGE_MP4 = 35

    /** The longest version, header or container name read ("TEXV0005" has 8), and the longest video condition text. */
    private const val MAX_MAGIC = 16
    private const val MAX_CONDITION = 64 * 1024

    /** Offset of the 7 header ints (after "TEXV0005\0TEXI0001\0"). */
    const val HEADER_INTS_AT = 18

    /** Where [parse] reads from: an array, or an entry inside the package file (read in small windows). */
    private interface Input {
        val size: Int
        fun byte(p: Int): Byte
    }

    private class ArrayInput(val b: ByteArray) : Input {
        override val size: Int get() = b.size
        override fun byte(p: Int): Byte = b[p]
    }

    private class FileInput(val f: RandomAccessFile, val start: Long, override val size: Int) : Input {
        private val buf = ByteArray(4096)
        private var at = -1
        private var len = 0

        override fun byte(p: Int): Byte {
            if (at < 0 || p < at || p >= at + len) {
                at = p
                len = minOf(buf.size, size - p)
                f.seek(start + p)
                f.readFully(buf, 0, len)
            }
            return buf[p - at]
        }
    }

    private class Cur(val b: Input) {
        var p = 0
        fun i32(): Int {
            if (p > b.size - 4) throw TexFormatException("texture file is cut short")
            val v = (b.byte(p).toInt() and 0xff) or ((b.byte(p + 1).toInt() and 0xff) shl 8) or
                ((b.byte(p + 2).toInt() and 0xff) shl 16) or ((b.byte(p + 3).toInt() and 0xff) shl 24)
            p += 4
            return v
        }

        /**
         * A zero-terminated ISO-8859-1 string of at most [max] characters; a longer one is not
         * read to its end (a non-TEX file named .tex can be large and have no zero byte, review
         * 2C-L4) but refused with [tooLong]'s message for the characters read so far.
         */
        fun cstr(max: Int, tooLong: (String) -> String): String {
            val sb = StringBuilder()
            while (p < b.size && b.byte(p) != 0.toByte()) {
                if (sb.length >= max) throw TexFormatException(tooLong(sb.toString()))
                sb.append((b.byte(p++).toInt() and 0xff).toChar())
            }
            if (p >= b.size) throw TexFormatException("texture file is cut short")
            p++
            return sb.toString()
        }
    }

    /** Parses [b]; throws [TexFormatException] for anything but TEXV0005 / TEXI0001 / TEXB0001-0004. */
    fun parse(b: ByteArray): TexInfo = parse(ArrayInput(b))

    /**
     * As [parse] for the [size] bytes at [start] in [f], reading only the headers and mip records:
     * a texture that is only copied is never loaded whole. Offsets in the result count from [start].
     */
    fun parse(f: RandomAccessFile, start: Long, size: Int): TexInfo = parse(FileInput(f, start, size))

    private fun parse(b: Input): TexInfo {
        val c = Cur(b)
        val v = c.cstr(MAX_MAGIC) { "unknown texture version ${printable(it)}" }
        if (v != "TEXV0005") throw TexFormatException("unknown texture version ${printable(v)}")
        val i = c.cstr(MAX_MAGIC) { "unknown texture header ${printable(it)}" }
        if (i != "TEXI0001") throw TexFormatException("unknown texture header ${printable(i)}")
        val format = c.i32()
        val flags = c.i32()
        val texW = c.i32()
        val texH = c.i32()
        val imgW = c.i32()
        val imgH = c.i32()
        val unk = c.i32()
        val container = c.cstr(MAX_MAGIC) { "unknown texture container ${printable(it)}" }
        if (!container.matches(Regex("TEXB000[1-4]"))) throw TexFormatException("unknown texture container ${printable(container)}")
        val count = c.i32()
        if (count < 0 || count > 4096) throw TexFormatException("bad image count $count")
        var imageFormat = -1
        var isVideoMp4 = 0
        if (container == "TEXB0003") imageFormat = c.i32()
        if (container == "TEXB0004") {
            imageFormat = c.i32()
            isVideoMp4 = c.i32()
        }
        val v4 = container == "TEXB0004" && (imageFormat == IMAGE_MP4 || (imageFormat == -1 && isVideoMp4 == 1))
        val images = ArrayList<List<TexMip>>(count)
        repeat(count) {
            val mc = c.i32()
            if (mc < 0 || mc > 64) throw TexFormatException("bad mip count $mc")
            val mips = ArrayList<TexMip>(mc)
            repeat(mc) {
                if (v4) {
                    c.i32(); c.i32(); c.cstr(MAX_CONDITION) { "texture video condition longer than $MAX_CONDITION characters" }; c.i32()
                }
                val w = c.i32()
                val h = c.i32()
                var lz = 0
                var dec = 0
                if (container != "TEXB0001") {
                    lz = c.i32()
                    dec = c.i32()
                }
                val size = c.i32()
                // Written so a size near Int.MAX_VALUE can't overflow past the check.
                if (size < 0 || size > b.size - c.p) throw TexFormatException("texture data out of bounds")
                mips += TexMip(w, h, lz, dec, c.p, size)
                c.p += size
            }
            images += mips
        }
        val frameTable = b.size - c.p >= 4 && (0 until 4).all { b.byte(c.p + it) == "TEXS"[it].code.toByte() }
        return TexInfo(format, flags, texW, texH, imgW, imgH, unk, container, imageFormat, isVideoMp4, images, c.p, b.size, frameTable)
    }

    private fun printable(s: String) = "\"" + s.take(12).map { if (it in ' '..'~') it else '?' }.joinToString("") + "\""

    /**
     * The start of a materialized (raw RGBA8) texture: RGBA8888, the source flags and unk, header
     * sizes [hdrW] x [hdrH] (the logical size before any reduction; repkg-Re: "rewriting the four
     * header values to the reduced size made a background disappear on a real phone"), container
     * TEXB0004 with image format -1 and no video. The images follow, then the source's tail.
     */
    fun materializedHeader(t: TexInfo, hdrW: Int, hdrH: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream(64)
        o.write(Le.cstr("TEXV0005"))
        o.write(Le.cstr("TEXI0001"))
        for (v in intArrayOf(FORMAT_RGBA8888, t.flags, hdrW, hdrH, hdrW, hdrH, t.unk)) o.write(Le.bytes(v))
        o.write(Le.cstr("TEXB0004"))
        o.write(Le.bytes(t.images.size))
        o.write(Le.bytes(-1))
        o.write(Le.bytes(0))
        return o.toByteArray()
    }

    /** The 20 bytes before a mip's data (TEXB0002/3/4 layout): w, h, isLZ4, decompressedSize, size. */
    fun mipRecordHeader(w: Int, h: Int, lz4: Boolean, rawSize: Int, storedSize: Int): ByteArray {
        val o = ByteArray(20)
        intArrayOf(w, h, if (lz4) 1 else 0, rawSize, storedSize).forEachIndexed { k, v -> Le.bytes(v).copyInto(o, k * 4) }
        return o
    }
}
