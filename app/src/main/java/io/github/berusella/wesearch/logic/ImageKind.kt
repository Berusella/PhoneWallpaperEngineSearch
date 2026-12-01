package io.github.berusella.wesearch.logic

/**
 * What an image file really is, from its first bytes (not its URL or name: Workshop preview
 * URLs have no extension, and the same URL can serve a JPEG or a GIF). Only animated kinds get
 * a Play control on the detail screen.
 */
enum class ImageKind(val animated: Boolean) {
    GIF_ANIMATED(true),
    GIF_STILL(false),
    WEBP_ANIMATED(true),
    WEBP_STILL(false),
    JPEG(false),
    PNG(false),
    UNKNOWN(false),
    ;

    companion object {
        /** Bytes [sniff] wants to see: enough for every header it reads. */
        const val HEADER_BYTES = 32

        /**
         * [head]: the file's first bytes. A GIF counts as animated when its header is complete
         * and [frames] (when known) is above 1; with only the header, every GIF87a/GIF89a file
         * counts as possibly animated, since frames come later in the file.
         */
        fun sniff(head: ByteArray, frames: Int? = null): ImageKind {
            fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
            fun ascii(from: Int, s: String) = s.indices.all { at(from + it) == s[it].code }
            return when {
                ascii(0, "GIF87a") || ascii(0, "GIF89a") -> if (frames != null && frames <= 1) GIF_STILL else GIF_ANIMATED
                at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> JPEG
                at(0) == 0x89 && ascii(1, "PNG") -> PNG
                ascii(0, "RIFF") && ascii(8, "WEBP") -> when {
                    // VP8X extended header: flags byte at 20, bit 1 (0x02) = animation.
                    ascii(12, "VP8X") && at(20) >= 0 && (at(20) and 0x02) != 0 -> WEBP_ANIMATED
                    else -> WEBP_STILL
                }
                else -> UNKNOWN
            }
        }

        /**
         * Counts the image frames in a whole GIF file (walks the block structure; stops at the
         * trailer or at the first damaged block). Used to tell a one-frame GIF from an animation.
         */
        fun gifFrames(b: ByteArray, max: Int = 2): Int {
            if (b.size < 13 || !(b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte())) return 0
            fun u(i: Int) = b[i].toInt() and 0xFF
            var i = 13
            val flags = u(10)
            if (flags and 0x80 != 0) i += 3 * (2 shl (flags and 7))
            var frames = 0
            fun skipSubBlocks(): Boolean {
                while (i < b.size) {
                    val n = u(i)
                    i += 1
                    if (n == 0) return true
                    i += n
                }
                return false
            }
            while (i < b.size) {
                when (u(i)) {
                    0x21 -> { // extension: label, then sub-blocks
                        i += 2
                        if (!skipSubBlocks()) return frames
                    }
                    0x2C -> { // image descriptor
                        frames++
                        if (frames >= max) return frames
                        if (i + 10 > b.size) return frames
                        val f = u(i + 9)
                        i += 10
                        if (f and 0x80 != 0) i += 3 * (2 shl (f and 7))
                        i += 1 // LZW minimum code size
                        if (!skipSubBlocks()) return frames
                    }
                    else -> return frames // 0x3B trailer, or damage
                }
            }
            return frames
        }

        /**
         * [gifFrames] on a stream, without holding the file: block data is skipped, so a
         * many-MB GIF costs a few KB of memory. Stops at [max] frames (2 decide "animated").
         */
        fun gifFrames(input: java.io.InputStream, max: Int = 2): Int {
            fun u(): Int = input.read()
            fun skip(n: Long): Boolean {
                var left = n
                while (left > 0) {
                    val k = input.skip(left)
                    if (k > 0) {
                        left -= k
                    } else {
                        if (input.read() < 0) return false
                        left--
                    }
                }
                return true
            }
            val head = ByteArray(13)
            var got = 0
            while (got < 13) {
                val k = input.read(head, got, 13 - got)
                if (k < 0) return 0
                got += k
            }
            if (!(head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'F'.code.toByte())) return 0
            val flags = head[10].toInt() and 0xFF
            if (flags and 0x80 != 0 && !skip(3L * (2 shl (flags and 7)))) return 0
            var frames = 0
            fun skipSubBlocks(): Boolean {
                while (true) {
                    val n = u()
                    if (n < 0) return false
                    if (n == 0) return true
                    if (!skip(n.toLong())) return false
                }
            }
            while (true) {
                when (u()) {
                    0x21 -> { // extension: label, then sub-blocks
                        if (u() < 0 || !skipSubBlocks()) return frames
                    }
                    0x2C -> { // image descriptor
                        frames++
                        if (frames >= max) return frames
                        if (!skip(8)) return frames
                        val f = u()
                        if (f < 0) return frames
                        if (f and 0x80 != 0 && !skip(3L * (2 shl (f and 7)))) return frames
                        if (u() < 0) return frames // LZW minimum code size
                        if (!skipSubBlocks()) return frames
                    }
                    else -> return frames // 0x3B trailer, end of data, or damage
                }
            }
        }
    }
}
