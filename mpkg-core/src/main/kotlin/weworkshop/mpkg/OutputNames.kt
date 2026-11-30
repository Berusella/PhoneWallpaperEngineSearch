package weworkshop.mpkg

import java.text.Normalizer

/** File names of converted packages: `<id> - <title>.mpkg`, or `<id>.mpkg` when the title gives nothing usable. */
object OutputNames {
    const val EXT = ".mpkg"

    /** At most this many characters of the title... */
    const val MAX_TITLE_CHARS = 80

    /** ...and this many UTF-8 bytes, so the whole name stays far below the 255-byte limit. */
    const val MAX_TITLE_BYTES = 160

    private val NAME = Regex("^([0-9]{1,20})(?: - .+)?\\.mpkg$")

    fun fileName(id: Long, title: String?): String {
        require(id > 0) { "item id must be positive" }
        val t = sanitizeTitle(title)
        return if (t == null) "$id$EXT" else "$id - $t$EXT"
    }

    /**
     * A title made safe as part of a file name, or null when nothing is left. Kept: letters and
     * digits of any script, spaces and a few plain marks. Dropped: path separators, control and
     * format characters, emoji and other symbols, characters that FAT and Windows refuse. Runs of
     * spaces become one; leading dots and spaces and trailing dots and spaces go (no hidden files,
     * no "." or ".."); then the length is capped without splitting a character.
     */
    fun sanitizeTitle(title: String?): String? {
        if (title == null) return null
        val norm = Normalizer.normalize(title, Normalizer.Form.NFC)
        val sb = StringBuilder()
        var i = 0
        while (i < norm.length) {
            val cp = norm.codePointAt(i)
            i += Character.charCount(cp)
            sb.append(
                when {
                    Character.isLetterOrDigit(cp) -> String(Character.toChars(cp))
                    cp < 0x80 && cp.toChar() in KEEP -> cp.toChar().toString()
                    Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> " "
                    // separators and marks that are not allowed: a space keeps the words apart
                    cp < 0x80 -> " "
                    Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
                        Character.getType(cp) == Character.COMBINING_SPACING_MARK.toInt() -> String(Character.toChars(cp))
                    else -> ""
                },
            )
        }
        var t = sb.toString().replace(Regex(" {2,}"), " ")
        t = t.trimStart(' ', '.').trimEnd(' ', '.')
        t = cap(t)
        t = t.trimEnd(' ', '.')
        return t.ifEmpty { null }
    }

    /** Plain ASCII marks kept in titles. Not kept: / \ : * ? " < > | and control characters. */
    private const val KEEP = "-_.,()[]'&+!#@%=~;"

    private fun cap(s: String): String {
        val out = StringBuilder()
        var chars = 0
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            val b = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (chars + 1 > MAX_TITLE_CHARS || bytes + b > MAX_TITLE_BYTES) break
            out.appendCodePoint(cp)
            chars++
            bytes += b
            i += n
        }
        return out.toString()
    }

    /** The item id of a converted package's file name, or null when it isn't one. */
    fun idOf(fileName: String): Long? {
        val m = NAME.matchEntire(fileName) ?: return null
        return m.groupValues[1].toLongOrNull()?.takeIf { it > 0 }
    }

    /** A leftover from an interrupted write (`.<name>.mpkg.part`). */
    fun isPart(fileName: String): Boolean = fileName.startsWith(".") && fileName.endsWith(EXT + ".part")
}
