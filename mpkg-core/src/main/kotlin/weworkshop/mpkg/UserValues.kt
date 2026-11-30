package weworkshop.mpkg

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode

/**
 * Copies each user property's current value from project.json (`general.properties.<name>.value`)
 * into the scene.json bindings that use it: `{"user": "<name>", "value": V}` and
 * `{"user": {"name": "<name>", "condition": ...}, "value": V}`. The "user" key stays, so an app
 * that does read project.json still can.
 *
 * Why: desktop Wallpaper Engine applies the property values; the Android app showed the values
 * stored in scene.json instead (a tint that should be cyan stayed red, colours cycled five times
 * too fast) until the experiment baked them in, and that file worked on the phone. Own analysis;
 * the reference converters copy scene.json unchanged.
 *
 * A port of the experiment's `postprocess.py bake`, with the same value forms so the output is
 * byte-identical: a colour ("r g b" in both files) gets scene.json's 5-decimal style; a bool
 * binding gets Python's truth value; otherwise the project value as Python's json.dumps writes it
 * (repr of floats, `\uXXXX` for non-ASCII). Numbers that are equal (1 and 1.0) are not rewritten.
 * Only the value token changes; the rest of the file keeps its bytes.
 *
 * Deliberate differences from bake, none of which touches the scene it was proven on: a binding
 * with a condition (`"condition": "1"`, "on when the property's value is 1") gets the
 * comparison's result, where bake's tree pass would have written the property's truth value
 * (its text pass, which wrote the files, never touched these); the 5-decimal form is used only
 * where scene.json holds a colour (bake would turn a combo's "1" into "1.00000"); a string where
 * scene.json has a number, or the reverse, and a property value that is not a string, number or
 * boolean are left alone.
 */
object UserValues {
    class Result(val bytes: ByteArray, val changes: List<String>) {
        val changed: Boolean get() = changes.isNotEmpty()
    }

    /** Unchanged [scene] (same array) when nothing differs or either file can't be read. */
    fun bake(scene: ByteArray, projectJson: ByteArray): Result {
        val props = properties(projectJson) ?: return Result(scene, emptyList())
        if (props.isEmpty()) return Result(scene, emptyList())
        val text = String(scene, Charsets.UTF_8)
        if (text.startsWith("﻿")) return Result(scene, emptyList())
        val tree = MiniJson.parseOrNull(text) ?: return Result(scene, emptyList())
        val edits = ArrayList<Triple<Int, Int, String>>()
        val log = ArrayList<String>()
        walk(tree, props, edits, log)
        if (edits.isEmpty()) return Result(scene, emptyList())
        val sb = StringBuilder(text)
        for ((s, e, v) in edits.sortedByDescending { it.first }) sb.replace(s, e, v)
        return Result(sb.toString().toByteArray(Charsets.UTF_8), log)
    }

    /** project.json's `general.properties` as name -> value ([MiniJson.Scalar] values only). */
    private fun properties(projectJson: ByteArray): Map<String, MiniJson.Scalar>? {
        var t = String(projectJson, Charsets.UTF_8)
        if (t.startsWith("﻿")) t = t.substring(1)
        val root = MiniJson.parseOrNull(t) as? Map<*, *> ?: return null
        val props = (root["general"] as? Map<*, *>)?.get("properties") as? Map<*, *> ?: return null
        val out = LinkedHashMap<String, MiniJson.Scalar>()
        for ((k, v) in props) {
            val value = (v as? Map<*, *>)?.get("value") as? MiniJson.Scalar ?: continue
            if (value.value == null) continue
            out[k as String] = value
        }
        return out
    }

    private fun walk(node: Any?, props: Map<String, MiniJson.Scalar>, edits: MutableList<Triple<Int, Int, String>>, log: MutableList<String>) {
        when (node) {
            is Map<*, *> -> {
                val user = node["user"]
                val old = node["value"] as? MiniJson.Scalar
                if (user != null && old != null && old.value != null) {
                    val name: String?
                    val condition: String?
                    when (user) {
                        is MiniJson.Scalar -> {
                            name = user.value as? String
                            condition = null
                        }
                        is Map<*, *> -> {
                            name = (user["name"] as? MiniJson.Scalar)?.value as? String
                            condition = (user["condition"] as? MiniJson.Scalar)?.value?.let { conditionText(it) }
                        }
                        else -> {
                            name = null
                            condition = null
                        }
                    }
                    val prop = name?.let { props[it] }
                    if (prop != null) {
                        val oldV = Py.of(old.value)
                        val propV = Py.of(prop.value)
                        val newV = if (condition != null && oldV is Py.Bool) {
                            Py.Bool(conditionText(prop.value) == condition)
                        } else {
                            sceneValue(propV, oldV)
                        }
                        if (newV != null && !Py.equal(newV, oldV)) {
                            val txt = Py.dumps(newV)
                            edits += Triple(old.start, old.end, txt)
                            log += "user \"$name\" ${Py.dumps(oldV)} -> $txt"
                        }
                    }
                }
                for (v in node.values) walk(v, props, edits, log)
            }
            is List<*> -> for (v in node) walk(v, props, edits, log)
        }
    }

    /** How a combo value compares with a condition: "1" and 1 both read "1". */
    private fun conditionText(v: Any?): String = when (v) {
        is MiniJson.Num -> BigDecimal(v.text).let { if (it.signum() == 0) "0" else it.stripTrailingZeros().toPlainString() }
        else -> v.toString()
    }

    /** bake's scene_value(). */
    private fun sceneValue(v: Py, old: Py): Py? {
        if (old is Py.Str && v is Py.Str) {
            // bake formats every pair of strings as a colour when it can; here only colours ("r g b").
            if (old.s.trim().split(Regex("\\s+")).size < 2) return v
            return colour(v.s)?.let { Py.Str(it) } ?: v
        }
        if (old is Py.Bool || v is Py.Bool) return Py.Bool(Py.truth(v))
        // A string where scene.json has a number, or the other way round: left alone.
        if ((old is Py.Str) != (v is Py.Str)) return null
        return v
    }

    private val PY_FLOAT = Regex("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")

    /** ' '.join(f'{float(x):.5f}' for x in v.split()), or null when a part isn't a number. */
    internal fun colour(v: String): String? {
        val parts = v.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        for (p in parts) {
            if (!PY_FLOAT.matches(p)) return null
            val d = p.toDouble()
            if (d.isInfinite() || d.isNaN()) return null
            val s = BigDecimal(d).setScale(5, RoundingMode.HALF_EVEN).toPlainString()
            out += if ((d < 0 || 1.0 / d < 0) && !s.startsWith("-")) "-$s" else s
        }
        return out.joinToString(" ")
    }

    /** The few Python value semantics bake depends on. */
    internal sealed class Py {
        data class Str(val s: String) : Py()
        data class Whole(val v: BigInteger) : Py()
        data class Real(val v: Double) : Py()
        data class Bool(val v: Boolean) : Py()

        companion object {
            fun of(v: Any?): Py = when (v) {
                is String -> Str(v)
                is Boolean -> Bool(v)
                is MiniJson.Num -> if (v.isInteger) Whole(BigInteger(v.text)) else Real(v.text.toDouble())
                else -> throw IllegalArgumentException("not a scalar: $v")
            }

            fun truth(v: Py): Boolean = when (v) {
                is Str -> v.s.isNotEmpty()
                is Whole -> v.v.signum() != 0
                is Real -> v.v != 0.0
                is Bool -> v.v
            }

            private fun number(v: Py): BigDecimal? = when (v) {
                is Whole -> BigDecimal(v.v)
                is Bool -> if (v.v) BigDecimal.ONE else BigDecimal.ZERO
                is Real -> if (v.v.isNaN() || v.v.isInfinite()) null else BigDecimal(v.v)
                is Str -> null
            }

            /** Python's ==. */
            fun equal(a: Py, b: Py): Boolean {
                if (a is Str || b is Str) return a == b
                if (a is Real && b is Real) return a.v == b.v
                val x = number(a) ?: return false
                val y = number(b) ?: return false
                return x.compareTo(y) == 0
            }

            /** json.dumps(). */
            fun dumps(v: Py): String = when (v) {
                is Bool -> if (v.v) "true" else "false"
                is Whole -> v.v.toString()
                is Real -> repr(v.v)
                is Str -> quote(v.s)
            }

            fun quote(s: String): String {
                val sb = StringBuilder("\"")
                for (c in s) {
                    when {
                        c == '"' -> sb.append("\\\"")
                        c == '\\' -> sb.append("\\\\")
                        c == '\n' -> sb.append("\\n")
                        c == '\r' -> sb.append("\\r")
                        c == '\t' -> sb.append("\\t")
                        c == '\b' -> sb.append("\\b")
                        c == '\u000C' -> sb.append("\\f")
                        c < ' ' || c > '~' -> sb.append(String.format(java.util.Locale.ROOT, "\\u%04x", c.code))
                        else -> sb.append(c)
                    }
                }
                return sb.append('"').toString()
            }

            /** Python's repr(float): the shortest digits that read back as [d], fixed or exponent form. */
            fun repr(d: Double): String {
                if (d.isNaN()) return "NaN"
                if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
                if (d == 0.0) return if (1.0 / d < 0) "-0.0" else "0.0"
                val exact = BigDecimal(d)
                var best = exact
                for (p in 1..17) {
                    val r = exact.round(MathContext(p, RoundingMode.HALF_EVEN))
                    if (r.toDouble() == d) {
                        best = r
                        break
                    }
                }
                val b = best.stripTrailingZeros()
                val digits = b.unscaledValue().abs().toString()
                val decpt = digits.length - b.scale()
                val sign = if (d < 0) "-" else ""
                return if (decpt <= -4 || decpt > 16) {
                    val mant = if (digits.length == 1) digits else digits[0] + "." + digits.substring(1)
                    val e = decpt - 1
                    sign + mant + "e" + (if (e < 0) "-" else "+") + String.format(java.util.Locale.ROOT, "%02d", Math.abs(e))
                } else if (decpt <= 0) {
                    sign + "0." + "0".repeat(-decpt) + digits
                } else if (decpt >= digits.length) {
                    sign + digits + "0".repeat(decpt - digits.length) + ".0"
                } else {
                    sign + digits.substring(0, decpt) + "." + digits.substring(decpt)
                }
            }
        }
    }
}
