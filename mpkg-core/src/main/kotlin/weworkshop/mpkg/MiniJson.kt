package weworkshop.mpkg

/**
 * A small JSON reader for scene.json, project.json and the effect and material files (mpkg-core
 * has no dependencies). Objects become [LinkedHashMap]s, arrays [List]s; every string, number,
 * boolean and null becomes a [Scalar] that remembers where its token is in the text, so a value
 * can be replaced in place without touching anything else in the file.
 */
internal object MiniJson {
    /** A number token, kept as written ("0.64999998", "1", "1e-05"). */
    class Num(val text: String) {
        val isInteger: Boolean get() = text.none { it == '.' || it == 'e' || it == 'E' }
        override fun toString() = text
    }

    /** A string, [Num], Boolean or null at [start] until [end] (exclusive) in the parsed text. */
    class Scalar(val start: Int, val end: Int, val value: Any?) {
        override fun toString() = "Scalar($value)"
    }

    class JsonException(message: String) : Exception(message)

    /** The longest number token read. */
    const val MAX_NUMBER = 64

    fun parse(s: String): Any? {
        val p = P(s)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.i != s.length) throw JsonException("text after the JSON value at ${p.i}")
        return v
    }

    /** null when [s] isn't JSON. */
    fun parseOrNull(s: String): Any? = try {
        parse(s)
    } catch (e: JsonException) {
        null
    } catch (e: IndexOutOfBoundsException) {
        null
    } catch (e: NumberFormatException) {
        null
    }

    /** The object's member [key] as a map, list or plain value (a [Scalar]'s value). */
    fun Any?.obj(key: String): Any? = (this as? Map<*, *>)?.get(key).let { if (it is Scalar) it.value else it }

    fun Any?.str(key: String): String? = obj(key) as? String

    private class P(val s: String) {
        var i = 0

        fun ws() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun value(depth: Int): Any? {
            if (depth > 200) throw JsonException("nested too deeply")
            if (i >= s.length) throw JsonException("unexpected end")
            return when (val c = s[i]) {
                '{' -> {
                    i++
                    val m = LinkedHashMap<String, Any?>()
                    ws()
                    if (s[i] == '}') {
                        i++
                        return m
                    }
                    while (true) {
                        ws()
                        if (s[i] != '"') throw JsonException("expected a key at $i")
                        val k = string()
                        ws()
                        if (s[i] != ':') throw JsonException("expected : at $i")
                        i++
                        ws()
                        m[k] = value(depth + 1)
                        ws()
                        when (s[i]) {
                            ',' -> i++
                            '}' -> {
                                i++
                                return m
                            }
                            else -> throw JsonException("expected , or } at $i")
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    m
                }
                '[' -> {
                    i++
                    val l = ArrayList<Any?>()
                    ws()
                    if (s[i] == ']') {
                        i++
                        return l
                    }
                    while (true) {
                        ws()
                        l += value(depth + 1)
                        ws()
                        when (s[i]) {
                            ',' -> i++
                            ']' -> {
                                i++
                                return l
                            }
                            else -> throw JsonException("expected , or ] at $i")
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    l
                }
                '"' -> {
                    val st = i
                    val v = string()
                    Scalar(st, i, v)
                }
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> {
                    if (c != '-' && c !in '0'..'9') throw JsonException("unexpected '$c' at $i")
                    val st = i
                    if (s[i] == '-') i++
                    while (i < s.length && (s[i] in '0'..'9' || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
                    // Real numbers are under 25 characters; a huge one would cost seconds to read and to log.
                    if (i - st > MAX_NUMBER) throw JsonException("number too long at $st")
                    val t = s.substring(st, i)
                    if (!NUMBER.matches(t)) throw JsonException("bad number $t")
                    Scalar(st, i, Num(t))
                }
            }
        }

        fun word(w: String, v: Any?): Scalar {
            if (!s.startsWith(w, i)) throw JsonException("unexpected text at $i")
            val st = i
            i += w.length
            return Scalar(st, i, v)
        }

        fun string(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> throw JsonException("bad escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
    }

    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
}
