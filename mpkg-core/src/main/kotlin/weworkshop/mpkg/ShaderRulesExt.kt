package weworkshop.mpkg

import java.util.regex.Matcher
import java.util.regex.Pattern

/*
 * More desktop GLSL -> GLSL ES rules, after int-literal and common-blur. Ported line for line from
 * the experiment's Converter2.java (ShaderExt), whose output for two scenes compiled on the phone
 * (Adreno 512); the rule order and the replacement texts are the same, so the files are too. Every
 * rule leaves comments alone (// and block comments). Where a rule is narrower than Converter2,
 * the comment says so; none of those cases occurs in the tested scenes.
 */

/** Text helpers shared by the rules below. */
internal object GlslText {
    /** True for every character inside a // or block comment. */
    fun commentMask(s: String): BooleanArray {
        val m = BooleanArray(s.length)
        var i = 0
        while (i < s.length) {
            if (s.startsWith("//", i)) {
                while (i < s.length && s[i] != '\n') m[i++] = true
            } else if (s.startsWith("/*", i)) {
                var e = s.indexOf("*/", i + 2)
                e = if (e < 0) s.length else e + 2
                while (i < e) m[i++] = true
                continue
            }
            i++
        }
        return m
    }

    /** Replaces every match of [p] outside comments (and outside [skip]) with [f]'s text. Counts only real changes. */
    fun codeReplace(text: String, p: Pattern, skip: BooleanArray? = null, f: (Matcher) -> String): Pair<String, Int> {
        val mask = commentMask(text)
        val mm = p.matcher(text)
        val sb = StringBuilder()
        var last = 0
        var n = 0
        while (mm.find()) {
            if (mask[mm.start()] || (skip != null && skip[mm.start()])) continue
            val rep = f(mm)
            if (rep == mm.group()) continue
            sb.append(text, last, mm.start()).append(rep)
            last = mm.end()
            n++
        }
        if (n == 0) return text to 0
        sb.append(text, last, text.length)
        return sb.toString() to n
    }

    /** True for every character on a `#include` line. */
    fun includeLines(s: String): BooleanArray {
        val m = BooleanArray(s.length)
        val inc = Pattern.compile("(?m)^[ \\t]*#[ \\t]*include\\b.*$").matcher(s)
        while (inc.find()) for (i in inc.start() until inc.end()) m[i] = true
        return m
    }
}

/**
 * `sample` is a reserved word in GLSL ES 3.00; Wallpaper Engine's own mobile export renames it to
 * `_sample`. Port of MacroCN/we-mpkg src/shadercompat.js rewriteSampleKeyword and
 * ChEnLeo-7/WallHub2.0-For-Android WorkshopConverter.kt ShaderCompatibility.rewrite (both MIT).
 * Narrower than Converter2: `#include` lines are left alone (a file name is not an identifier).
 */
object SampleKeywordRule : ShaderRule {
    override val name = "sample-keyword"
    private val P = Pattern.compile("\\bsample\\b")

    override fun apply(text: String): Pair<String, Int> = GlslText.codeReplace(text, P, GlslText.includeLines(text)) { "_sample" }
}

/**
 * The stock light-rays effect (effects/godrays_cast.frag) declares `const int sampleCount` and
 * then uses it in float arithmetic (`sampleCount - 1` into a const float, `i / sampleDrop`,
 * `30 / 50.0`): compile errors without implicit int -> float. Port of WallHub2.0
 * WorkshopConverter.kt (MIT): the count and the loop variable become floats. The rule runs only
 * when the count, the drop and the loop lines are all there (the stock shader); a shader with
 * just a `const int sampleCount` is valid and is not touched.
 */
object GodraysSamplesRule : ShaderRule {
    override val name = "godrays-samples"
    private val COUNT = Pattern.compile("const int sampleCount = (\\d+);")
    private val DROP = Pattern.compile(Pattern.quote("const float sampleDrop = sampleCount - 1;"))
    private val LOOP = Pattern.compile(Pattern.quote("for (int i = 0; i < sampleCount; ++i)"))
    private val DIVS = listOf("50.0", "4.0", "8.0", "15.0").map { it to Pattern.compile(Pattern.quote("30 / $it")) }

    override fun apply(text: String): Pair<String, Int> {
        val mask = GlslText.commentMask(text)
        fun inCode(p: Pattern): Boolean {
            val m = p.matcher(text)
            while (m.find()) if (!mask[m.start()]) return true
            return false
        }
        if (!inCode(COUNT) || !inCode(DROP) || !inCode(LOOP)) return text to 0
        var t = text
        var n = 0
        fun step(r: Pair<String, Int>) {
            t = r.first
            n += r.second
        }
        step(GlslText.codeReplace(t, COUNT) { "const float sampleCount = " + it.group(1) + ".0;" })
        step(GlslText.codeReplace(t, DROP) { "const float sampleDrop = sampleCount - 1.0;" })
        step(GlslText.codeReplace(t, LOOP) { "for (float i = 0.0; i < sampleCount; ++i)" })
        for ((d, p) in DIVS) step(GlslText.codeReplace(t, p) { "30.0 / $d" })
        return t to n
    }
}

/** `0.0f`: the C-style float suffix is not GLSL ES 1.00. The suffix goes (own analysis, from a Workshop blur shader). */
object FloatSuffixRule : ShaderRule {
    override val name = "float-suffix"
    private val P = Pattern.compile("(?<![\\w.])(\\d+\\.\\d*|\\.\\d+)[fF](?!\\w)")

    override fun apply(text: String): Pair<String, Int> = GlslText.codeReplace(text, P) { it.group(1) }
}

/**
 * `x.rgb = mix(x, y, m)` with a vec4 `x` and a vec3 `y` relies on HLSL-style truncation; GLSL ES
 * has no mix(vec4, vec3, float). The first argument becomes `x.rgb`. Own analysis, derived from
 * one Workshop hue-shift shader; deliberately narrow: only this exact shape, and only for a
 * variable declared as vec4 in the same file.
 */
object MixTruncationRule : ShaderRule {
    override val name = "mix-truncation"
    private val DECL = Pattern.compile("\\bvec4\\s+(\\w+)\\s*[=;]")
    private val P = Pattern.compile("\\b(\\w+)\\.rgb(\\s*=\\s*mix\\(\\s*)\\1(\\s*,)")

    override fun apply(text: String): Pair<String, Int> {
        val vec4s = HashSet<String>()
        val d = DECL.matcher(text)
        while (d.find()) vec4s += d.group(1)
        return GlslText.codeReplace(text, P) { m ->
            if (m.group(1) in vec4s) m.group(1) + ".rgb" + m.group(2) + m.group(1) + ".rgb" + m.group(3) else m.group()
        }
    }
}

/**
 * A user function named like a GLSL built-in (`const float fract(float x) { return x - floor(x); }`)
 * is an error in GLSL ES ("cannot redefine built-in functions"; a `const` return type is not
 * allowed either). Own analysis, derived from one Workshop ray-marching shader; deliberately
 * narrow: removed only when its whole body is one `return` that means the same as the built-in,
 * so calls keep working through the built-in. Anything else is left alone.
 */
object BuiltinRedefinitionRule : ShaderRule {
    override val name = "builtin-redef"
    const val MARK = "// [mpkg] removed redefinition of built-in "

    /** Built-ins whose one-line re-implementations are recognised as the same function. */
    private val SAME_AS_BUILTIN = linkedMapOf(
        "fract" to Pattern.compile("return\\s+(\\w+)\\s*-\\s*floor\\s*\\(\\s*\\1\\s*\\)\\s*;"),
    )

    override fun apply(text: String): Pair<String, Int> = apply(text, ShaderStage.OTHER) {}

    /**
     * The first `type fn(...) {` at a line start, as the pattern `^[ \t]*(?:const[ \t]+)?\w+[ \t]+fn[ \t]*\([^)]*\)\s*\{`
     * would find it, in linear time: as a single regex, `[^)]*` ran to the end of the file from
     * every candidate line (a 250 KB file of `a fract(` lines took over a minute, review 2C-L3).
     * Returns (start, index of the `{`), or null. [check] runs per candidate.
     */
    private fun findDefinition(t: String, fn: String, check: () -> Unit): Pair<Int, Int>? {
        val head = Pattern.compile("(?m)^[ \\t]*(?:const[ \\t]+)?\\w+[ \\t]+" + fn + "[ \\t]*\\(").matcher(t)
        var paren = -1 // the first ')' at or after the last candidate's '(' (candidates only move forward)
        var failedParen = -1 // a ')' already known not to be followed by `\s*{`
        while (head.find()) {
            check()
            if (paren < head.end()) paren = t.indexOf(')', head.end())
            if (paren < 0) return null
            if (paren == failedParen) continue
            var k = paren + 1
            while (k < t.length && (t[k] == ' ' || t[k] == '\t' || t[k] == '\n' || t[k] == '\u000B' || t[k] == '\u000C' || t[k] == '\r')) k++
            if (k < t.length && t[k] == '{') return head.start() to k
            failedParen = paren
        }
        return null
    }

    override fun apply(text: String, stage: ShaderStage, check: () -> Unit): Pair<String, Int> {
        var t = text
        var n = 0
        for ((fn, same) in SAME_AS_BUILTIN) {
            val (start, open) = findDefinition(t, fn, check) ?: continue
            if (GlslText.commentMask(t)[start]) continue
            var depth = 0
            var close = -1
            for (i in open until t.length) {
                if (t[i] == '{') {
                    depth++
                } else if (t[i] == '}' && --depth == 0) {
                    close = i
                    break
                }
            }
            if (close < 0) continue
            val body = t.substring(open + 1, close).trim { it <= ' ' }
            if (!same.matcher(body).matches()) continue
            var end = close + 1
            if (end < t.length && t[end] == '\n') end++
            t = t.substring(0, start) + MARK + fn + "()\n" + t.substring(end)
            n++
        }
        return t to n
    }
}

/**
 * `gl_Position` does not exist in a fragment shader on the phone; the desktop translation maps it
 * to the pixel position, which GLSL ES calls gl_FragCoord. Own analysis, derived from one
 * Workshop ray-marching shader. Fragment shaders only (in a vertex shader it is correct).
 */
object FragPositionRule : ShaderRule {
    override val name = "frag-position"
    private val P = Pattern.compile("\\bgl_Position\\b")

    override fun apply(text: String): Pair<String, Int> = text to 0

    override fun apply(text: String, stage: ShaderStage): Pair<String, Int> =
        if (stage == ShaderStage.FRAGMENT) GlslText.codeReplace(text, P) { "gl_FragCoord" } else text to 0
}

/**
 * tanh() exists only from GLSL ES 3.00. Calls are renamed to `_we_tanh`, with float/vec2/vec3/vec4
 * helpers put before the first function, so the shader compiles under ES 1.00 and 3.00 (a helper
 * named `tanh` would itself be a redefinition on 3.00). Own analysis. Narrower than Converter2:
 * a shader that defines its own tanh() is left alone (renaming it would clash with the helpers),
 * and so is one without a function to put the helpers before.
 */
object TanhRule : ShaderRule {
    override val name = "tanh"
    const val HELPERS =
        "// [mpkg] tanh() is GLSL ES 3.00 only; numerically stable form valid in ES 1.00 and 3.00\n" +
            "float _we_tanh(float x) { float e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
            "vec2 _we_tanh(vec2 x) { vec2 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
            "vec3 _we_tanh(vec3 x) { vec3 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
            "vec4 _we_tanh(vec4 x) { vec4 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n\n"
    private val CALL = Pattern.compile("\\btanh(\\s*\\()")
    private val OWN = Pattern.compile("(?m)^[ \\t]*(?:const[ \\t]+)?\\w+[ \\t]+tanh[ \\t]*\\([^;{]*\\)\\s*\\{")
    private val FUNCTION = Pattern.compile("(?m)^(?:const[ \\t]+)?(?:void|float|int|bool|vec[234]|mat[234])[ \\t]+\\w+[ \\t]*\\([^;{]*\\)\\s*\\{")

    private fun firstOutsideComments(p: Pattern, s: String): Int {
        val mask = GlslText.commentMask(s)
        val m = p.matcher(s)
        while (m.find()) if (!mask[m.start()]) return m.start()
        return -1
    }

    override fun apply(text: String): Pair<String, Int> {
        if (firstOutsideComments(OWN, text) >= 0) return text to 0
        val (out, n) = GlslText.codeReplace(text, CALL) { "_we_tanh" + it.group(1) }
        if (n == 0) return text to 0
        val at = firstOutsideComments(FUNCTION, out)
        if (at < 0) return text to 0
        return out.substring(0, at) + HELPERS + out.substring(at) to n
    }
}
