package weworkshop.mpkg

/**
 * Desktop GLSL -> GLSL ES compatibility for the scene's .frag/.vert files, as a list of small named
 * rules (more can be added when a shader fails on the phone). Every rule sees the text with "\n"
 * line ends; the file's CRLF style is put back afterwards. The bytes are read as ISO-8859-1, so
 * anything non-ASCII (comments) round-trips exactly. Unchanged files are copied byte for byte.
 */
/** Which stage a shader file is for (from its extension); some rules apply to one stage only. */
enum class ShaderStage {
    VERTEX, FRAGMENT, OTHER;

    companion object {
        fun of(name: String): ShaderStage = when (PkgFormat.extension(name)) {
            "frag" -> FRAGMENT
            "vert" -> VERTEX
            else -> OTHER
        }
    }
}

interface ShaderRule {
    /** Short name for the log ("int-literal", "common-blur"). */
    val name: String

    /** Returns the new text and the number of edits (0: [text] unchanged). */
    fun apply(text: String): Pair<String, Int>

    /** As [apply]; rules that depend on the stage override this. */
    fun apply(text: String, stage: ShaderStage): Pair<String, Int> = apply(text)

    /** As [apply]; a rule with a long loop calls [check] in it (it throws to cancel). */
    fun apply(text: String, stage: ShaderStage, check: () -> Unit): Pair<String, Int> = apply(text, stage)
}

/** [skipped]: why the rules were not run (a file or line too long for them), else null. */
class ShaderPatchResult(val bytes: ByteArray, val edits: Int, val fired: Map<String, Int>, val skipped: String? = null) {
    val changed: Boolean get() = edits > 0
}

object ShaderPatcher {
    /**
     * In this order: the experiment's Converter.patchShader (int-literal, common-blur), then its
     * Converter2 ShaderExt rules in their order. Files that worked on the phone came from exactly
     * this sequence.
     */
    val RULES: List<ShaderRule> = listOf(
        IntLiteralRule, CommonBlurRule,
        SampleKeywordRule, GodraysSamplesRule, FloatSuffixRule, MixTruncationRule, BuiltinRedefinitionRule, FragPositionRule, TanhRule,
    )

    /**
     * Shaders are a few KB with lines of a few hundred characters. The int-literal rule rescans a
     * line per literal, so a crafted file or line could take minutes; above these the rules are
     * skipped and the file is copied unchanged ([ShaderPatchResult.skipped]).
     */
    const val MAX_FILE = 256 * 1024
    const val MAX_LINE = 2048

    @JvmOverloads
    fun patch(src: ByteArray, rules: List<ShaderRule> = RULES, stage: ShaderStage = ShaderStage.OTHER, check: () -> Unit = {}): ShaderPatchResult {
        if (src.size > MAX_FILE) return ShaderPatchResult(src, 0, emptyMap(), "file larger than ${MAX_FILE / 1024} KB")
        val s = String(src, Charsets.ISO_8859_1)
        var lineStart = 0
        while (lineStart < s.length) {
            val nl = s.indexOf('\n', lineStart).let { if (it < 0) s.length else it }
            if (nl - lineStart > MAX_LINE) return ShaderPatchResult(src, 0, emptyMap(), "a line longer than $MAX_LINE characters")
            lineStart = nl + 1
        }
        val crlf = s.contains("\r\n")
        var text = if (crlf) s.replace("\r\n", "\n") else s
        var edits = 0
        val fired = LinkedHashMap<String, Int>()
        for (r in rules) {
            check()
            val (out, n) = r.apply(text, stage, check)
            if (n > 0) {
                fired[r.name] = n
                edits += n
                text = out
            }
        }
        if (edits == 0) return ShaderPatchResult(src, 0, fired)
        if (crlf) text = text.replace("\n", "\r\n")
        return ShaderPatchResult(text.toByteArray(Charsets.ISO_8859_1), edits, fired)
    }
}

/**
 * The common_blur.h rule (ChEnLeo-7/WallHub2.0-For-Android ShaderCompatibility.rewrite and
 * MacroCN/we-mpkg rewriteCommonBlurInclude, both MIT): the include declares g_Texture0 again on
 * the phone, a "redefinition" compile error. The shader's own hidden declaration becomes a
 * comment-only line and, when no plain declaration is left, one is put before the include.
 * Counts as one edit.
 */
object CommonBlurRule : ShaderRule {
    override val name = "common-blur"
    const val HIDDEN_DECL = "uniform sampler2D g_Texture0; // {\"hidden\":true}"
    const val HIDDEN_MARK = " // {\"hidden\":true}"
    const val BLUR_INCLUDE = "#include \"common_blur.h\""

    override fun apply(text: String): Pair<String, Int> {
        if (!text.contains(BLUR_INCLUDE) || !text.contains(HIDDEN_DECL)) return text to 0
        var out = text.replaceFirst(HIDDEN_DECL, HIDDEN_MARK)
        if (!out.contains("uniform sampler2D g_Texture0;")) {
            out = out.replaceFirst(BLUR_INCLUDE, "uniform sampler2D g_Texture0;\n$BLUR_INCLUDE")
        }
        return if (out == text) text to 0 else out to 1
    }
}

/**
 * GLSL ES has no implicit int -> float conversion: an integer literal in a float context gets
 * ".0". Port of the integer-literal rules of ReZe20/repkg-Re ShaderCompatPatcher.cs (MIT), taken
 * from its JavaScript port in MacroCN/we-mpkg src/shadercompat.js (MIT, patch() and helpers), via
 * the experiment's Converter.java (line for line, so the output is identical).
 *
 * Deliberately untouched: comments, preprocessor lines (#define values stay as written), array
 * subscripts, pure-int constructor arguments, int contexts, `for (int ...)` initialisers. When
 * unsure the literal is left alone. Each ".0" is one edit.
 */
object IntLiteralRule : ShaderRule {
    override val name = "int-literal"

    override fun apply(text: String): Pair<String, Int> = apply(text, ShaderStage.OTHER) {}

    override fun apply(text: String, stage: ShaderStage, check: () -> Unit): Pair<String, Int> {
        val hits = IntArray(1)
        val out = patch(text, hits, check)
        return if (hits[0] == 0) text to 0 else out to hits[0]
    }

    private val GENERIC = setOf(
        "min", "max", "clamp", "mix", "step", "smoothstep", "pow", "mod",
        "reflect", "refract", "faceforward", "distance", "length", "dot", "cross", "normalize",
    )
    private val LOD_THIRD = setOf("texSample2DLod", "texture2DLod", "textureLod")
    private val CONSTRUCTORS = setOf(
        "vec2", "vec3", "vec4", "bvec2", "bvec3", "bvec4", "ivec2",
        "ivec3", "ivec4", "uvec2", "uvec3", "uvec4", "mat2", "mat3", "mat4", "CAST1", "CAST2", "CAST3", "CAST4",
        "int", "uint", "bool", "float",
    )
    private val INT_TYPES = setOf("int", "bool", "ivec2", "ivec3", "ivec4", "uvec2", "uvec3", "uvec4")
    private val DECL_TYPES = listOf(
        "float", "int", "bool", "ivec2", "ivec3", "ivec4", "uvec2",
        "uvec3", "uvec4", "mat2", "mat3", "mat4", "vec2", "vec3", "vec4", "sampler2D", "sampler3D", "samplerCube",
    )
    private val FLOAT_CALL_PREFIXES = listOf(
        "vec", "mat", "min", "max", "clamp", "mix", "abs",
        "sign", "floor", "ceil", "fract", "round", "trunc", "pow", "sqrt", "inversesqrt", "normalize", "distance",
        "length", "dot", "cross", "reflect", "refract", "log2", "log", "exp2", "exp", "sin", "cos", "tan", "asin",
        "acos", "atan", "mod", "step", "smoothstep", "texture2D", "texture3D", "textureCube", "texture",
        "texSample2D", "CAST",
    )
    private val QUALIFIERS = listOf("in", "out", "const", "uniform", "inout")

    private class Sig(val returnType: String, val parameters: List<String>)
    private class Tables(val types: Map<String, String>, val funcs: Map<String, Sig>)
    private class Enclosing(val owner: String, val argIndex: Int, val bracket: Boolean, val openAt: Int)

    private fun isDigit(c: Char) = c in '0'..'9'
    private fun isWordChar(c: Char) = isDigit(c) || c in 'a'..'z' || c in 'A'..'Z' || c == '_'
    private fun isIdStart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '_'

    /** JS \s for the characters that can occur here (ISO-8859-1 decoded). */
    private fun ws(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C' || c == '\u000B' || c == ' '
    private fun isFloatType(t: String?) = t != null && (t == "float" || t == "vec2" || t == "vec3" || t == "vec4" || t == "mat2" || t == "mat3" || t == "mat4")
    private fun isIntType(t: String?) = t != null && t in INT_TYPES
    private fun isDeclType(w: String) = w in DECL_TYPES
    private fun at(s: String, i: Int): Char = if (i >= 0 && i < s.length) s[i] else '\u0000'
    private fun rtrim(s: String): String {
        var e = s.length
        while (e > 0 && ws(s[e - 1])) e--
        return s.substring(0, e)
    }

    private fun ltrim(s: String): String {
        var b = 0
        while (b < s.length && ws(s[b])) b++
        return s.substring(b)
    }

    private fun trim(s: String) = ltrim(rtrim(s))
    private fun stripComment(line: String): String {
        val i = line.indexOf("//")
        return if (i < 0) line else line.substring(0, i)
    }

    private fun patch(source: String, hitsOut: IntArray, check: () -> Unit): String {
        val t = buildTables(source)
        val lines = source.split("\n")
        val sb = StringBuilder(source.length + 64)
        var continued = false
        for (i in lines.indices) {
            check()
            val h = IntArray(1)
            // A line continuing a #define (the one before ends with a backslash) is preprocessor text too.
            sb.append(if (continued) lines[i] else rewriteLine(lines[i], t, h))
            continued = (continued || ltrim(lines[i]).startsWith("#")) && lines[i].endsWith("\\")
            hitsOut[0] += h[0]
            if (i < lines.size - 1) sb.append('\n')
        }
        return sb.toString()
    }

    private fun buildTables(source: String): Tables {
        val types = HashMap<String, String>()
        val funcs = HashMap<String, Sig>()
        // Declarations inside block comments don't count (a commented-out `float k;` made a later `int k` float).
        val mask = GlslText.commentMask(source)
        val code = CharArray(source.length) { if (mask[it] && source[it] != '\n') ' ' else source[it] }
        var continued = false
        for (raw in String(code).split("\n")) {
            val wasContinued = continued
            continued = (continued || ltrim(raw).startsWith("#")) && rtrim(raw).endsWith("\\")
            if (wasContinued) continue
            var line = stripComment(raw)
            var e = line.length
            while (e > 0 && line[e - 1] == '\r') e--
            line = line.substring(0, e)
            if (line.isEmpty() || line[0] == '#') continue
            val decl = tryMatchDeclaration(line)
            if (decl != null) for (n in decl.second) types.putIfAbsent(n, decl.first)
            val fn = tryMatchFunction(line)
            if (fn != null) {
                funcs[fn.name] = Sig(fn.ret, fn.params)
                for (i in fn.pnames.indices) {
                    val ty = if (i < fn.params.size) fn.params[i] else ""
                    if (ty.isNotEmpty()) types.putIfAbsent(fn.pnames[i], ty)
                }
            }
        }
        return Tables(types, funcs)
    }

    private fun rewriteLine(line: String, tables: Tables, hits: IntArray): String {
        if (line.isEmpty()) return line
        val head = ltrim(line)
        if (head.startsWith("//") || head.startsWith("#")) return line
        val cut = line.indexOf("//")
        val code = if (cut < 0) line else line.substring(0, cut)
        val tail = if (cut < 0) "" else line.substring(cut)
        val out = StringBuilder()
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            // A literal that starts with its point (`.5`, `.5e-3`) is copied whole: its exponent's
            // digits are not a new integer literal (`.5e-3.0`, review 2C-L2).
            if (c == '.' && i + 1 < n && isDigit(code[i + 1]) && (i == 0 || !isWordChar(code[i - 1]))) {
                var j = i + 1
                while (j < n && isDigit(code[j])) j++
                if (j < n && (code[j] == 'e' || code[j] == 'E')) {
                    var k = j + 1
                    if (k < n && (code[k] == '+' || code[k] == '-')) k++
                    if (k < n && isDigit(code[k])) {
                        j = k
                        while (j < n && isDigit(code[j])) j++
                    }
                }
                out.appendRange(code, i, j)
                i = j
                continue
            }
            if (!isDigit(c) || (i > 0 && (isWordChar(code[i - 1]) || code[i - 1] == '.'))) {
                out.append(c)
                i++
                continue
            }
            var j = i
            while (j < n && isDigit(code[j])) j++
            var isFloat = false
            if (j < n && code[j] == '.') {
                isFloat = true
                j++
                while (j < n && isDigit(code[j])) j++
            }
            // The exponent belongs to the literal also after a fraction (`1.0e-4`): otherwise its
            // digits were seen as a new integer literal and got ".0" (`1.0e-4.0`, a syntax error).
            if (j < n && (code[j] == 'e' || code[j] == 'E')) {
                var k = j + 1
                if (k < n && (code[k] == '+' || code[k] == '-')) k++
                if (k < n && isDigit(code[k])) {
                    isFloat = true
                    j = k
                    while (j < n && isDigit(code[j])) j++
                }
            }
            if ((j < n && isWordChar(code[j])) || isFloat) { // 10u, 2x, or already a float
                out.appendRange(code, i, j)
                i = j
                continue
            }
            if (classify(code.substring(0, i), code.substring(j), tables) != null) {
                out.appendRange(code, i, j).append(".0")
                hits[0]++
            } else {
                out.appendRange(code, i, j)
            }
            i = j
        }
        return if (hits[0] > 0) out.toString() + tail else line
    }

    private fun classify(beforeRaw: String, afterRaw: String, tables: Tables): String? {
        val b = rtrim(beforeRaw)
        val a = ltrim(afterRaw)
        if (b.isNotEmpty() && b[b.length - 1] == ':') return null
        val enc = findEnclosing(beforeRaw)
        if (enc.bracket) return null
        if (enc.owner in CONSTRUCTORS) {
            val span = beforeRaw.substring(enc.openAt + 1) + afterRaw
            val close = span.indexOf(')')
            val args = splitTop(if (close < 0) span else span.substring(0, close))
            val cur = if (args.isEmpty()) "" else args[minOf(enc.argIndex, args.size - 1)]
            return if (mentionsFloat(cur, tables)) "ctor-mixed" else null
        }
        if (containsForIntInit(beforeRaw)) return null
        val owner = enc.owner
        if (owner.isNotEmpty()) {
            if (owner in GENERIC) {
                val span = beforeRaw.substring(enc.openAt + 1) + afterRaw
                val close = span.indexOf(')')
                for (arg in splitTop(if (close < 0) span else span.substring(0, close))) {
                    if (mentionsFloat(arg, tables)) return "generic-builtin"
                }
                return null
            }
            if (owner in LOD_THIRD && enc.argIndex == 2) return "lod"
            val sig = tables.funcs[owner]
            if (sig != null) {
                val ty = if (enc.argIndex < sig.parameters.size) sig.parameters[enc.argIndex] else ""
                return if (isFloatType(ty)) "user-fn-float-param" else null
            }
        }
        val declType = tryMatchDeclarationInit(beforeRaw)
        if (declType != null) return if (isFloatType(declType)) "float-decl-init" else null
        val assigned = tryAssignmentTarget(b)
        if (assigned != null) {
            val ty = tables.types[assigned] ?: return null
            return if (isFloatType(ty)) "float-assign" else null
        }
        val leftOp = endsWithArithOp(b)
        val rightOp = startsWithArithOp(a)
        if (!leftOp && !rightOp) return null
        // The initialiser of an int declaration is an int expression (outside any call or
        // constructor), unless it is a condition (`int n = t > 0 ? 1 : 2;`), whose operands can be floats.
        if (enc.openAt < 0 && inIntDeclaration(beforeRaw, afterRaw)) return null
        if (leftOp) {
            val left = lastOperand(trimTrailingArithOp(b))
            if (left.isNotEmpty() && mentionsFloat(left, tables)) return "arith-mixed"
        }
        if (rightOp) {
            val right = firstOperand(trimLeadingArithOp(a))
            if (right.isNotEmpty() && mentionsFloat(right, tables)) return "arith-mixed"
        }
        return null
    }

    private fun mentionsFloat(expr: String?, tables: Tables): Boolean {
        val e = trim(expr ?: "")
        if (e.isEmpty()) return false
        for (i in 0 until e.length - 1) if (e[i] == '.' && isDigit(e[i + 1])) return true
        var i = 0
        while (i < e.length) {
            if (!isIdStart(e[i])) {
                i++
                continue
            }
            var j = i
            while (j < e.length && isWordChar(e[j])) j++
            val name = e.substring(i, j)
            i = j
            // A name the shader declares is judged by its declared type only: `int steps` is not
            // float because it starts with "step".
            val ty = tables.types[name]
            if (ty != null) {
                if (isFloatType(ty)) return true
                continue
            }
            val sig = tables.funcs[name]
            if (sig != null) {
                if (isFloatType(sig.returnType)) return true
                continue
            }
            // Otherwise only a built-in's exact name counts (`maxIter` from a #define is not `max`).
            if (name in FLOAT_BUILTINS) return true
        }
        return false
    }

    /** The float-returning built-ins and constructors (the reference's prefixes as exact names, with their numbered forms). */
    private val FLOAT_BUILTINS: Set<String> = FLOAT_CALL_PREFIXES.filter { it != "vec" && it != "mat" && it != "CAST" }.toSet() +
        setOf(
            "vec2", "vec3", "vec4", "mat2", "mat3", "mat4", "CAST1", "CAST2", "CAST3", "CAST4",
            "texSample2DLod", "texture2DLod", "texture2DProj", "textureLod", "textureCubeLod", "textureProj", "textureGrad",
            // Covered by the reference's prefixes too, and float-valued (review 2C-L1); not textureSize (an int).
            "sinh", "cosh", "tanh", "asinh", "acosh", "atanh", "modf", "roundEven", "matrixCompMult",
            "mat2x2", "mat2x3", "mat2x4", "mat3x2", "mat3x3", "mat3x4", "mat4x2", "mat4x3", "mat4x4",
            "CAST2X2", "CAST3X3", "CAST4X4",
            "texture2DProjLod", "texture3DLod", "texture3DProj", "texture3DProjLod", "textureProjLod",
            "textureOffset", "textureLodOffset", "textureProjOffset", "textureGradOffset", "textureProjGrad",
        )

    /**
     * `int n = ...` (also uint/ivec/uvec, const or precision-qualified) at the start of the current
     * statement. Not bool/bvec: their initialiser is a comparison, and its operands are often
     * floats (`bool b = t > 0;`, review 2C-M2).
     */
    private val INT_DECL_STATEMENT = Regex("^\\s*(?:(?:const|highp|mediump|lowp)\\s+)*(?:int|uint|[iu]vec[234])\\s+[A-Za-z_]\\w*\\s*(?:\\[[^\\]]*\\]\\s*)?=")

    /**
     * The literal (between [beforeRaw] and [afterRaw]) is in the initialiser of an int declaration
     * that has no comparison or `?` outside parentheses: then the whole initialiser is int
     * arithmetic. A comparison's operands can be floats, so such an initialiser is judged as any
     * other expression.
     */
    private fun inIntDeclaration(beforeRaw: String, afterRaw: String): Boolean {
        var s = beforeRaw.length - 1
        while (s >= 0 && beforeRaw[s] != ';' && beforeRaw[s] != '{' && beforeRaw[s] != '}') s--
        val statement = beforeRaw.substring(s + 1)
        val m = INT_DECL_STATEMENT.find(statement) ?: return false
        val semi = afterRaw.indexOf(';')
        return !hasTopLevelCondition(statement.substring(m.range.last + 1) + " " + (if (semi < 0) afterRaw else afterRaw.substring(0, semi)))
    }

    /** A comparison (`< > <= >= == !=`, not the shifts `<< >>`) or `?` outside parentheses and brackets. */
    private fun hasTopLevelCondition(e: String): Boolean {
        var depth = 0
        var i = 0
        while (i < e.length) {
            val c = e[i]
            when {
                c == '(' || c == '[' -> depth++
                c == ')' || c == ']' -> depth--
                depth != 0 -> {}
                c == '?' -> return true
                (c == '<' || c == '>') && at(e, i + 1) == c -> i++ // a shift
                c == '<' || c == '>' -> return true
                (c == '=' || c == '!') && at(e, i + 1) == '=' -> return true
            }
            i++
        }
        return false
    }

    private fun findEnclosing(s: String): Enclosing {
        var comma = 0
        var i = s.length - 1
        while (i >= 0) {
            val c = s[i]
            if (c == ')' || c == ']') {
                var depth = 0
                var k = i
                while (k >= 0) {
                    val cc = s[k]
                    if (cc == ')' || cc == ']') {
                        depth++
                    } else if (cc == '(' || cc == '[') {
                        depth--
                        if (depth == 0) break
                    }
                    k--
                }
                i = k - 1
                continue
            }
            if (c == '(' || c == '[') return Enclosing(trailingIdentifier(s.substring(0, i)), comma, c == '[', i)
            if (c == ',') comma++
            i--
        }
        return Enclosing("", comma, false, -1)
    }

    private fun trailingIdentifier(s: String): String {
        var end = s.length
        while (end > 0 && ws(s[end - 1])) end--
        var start = end
        while (start > 0 && isWordChar(s[start - 1])) start--
        return if (end > start) s.substring(start, end) else ""
    }

    private val TRAILING_NUM = Regex("(\\d+(?:\\.\\d*)?(?:[eE][+\\-]?\\d+)?)$")
    private val DIGITS = Regex("\\d+")

    private fun lastOperand(t: String): String {
        var end = t.length
        while (end > 0 && ws(t[end - 1])) end--
        val lit = TRAILING_NUM.find(t.substring(0, end))
        if (lit != null && lit.groupValues[1].contains(".")) return lit.groupValues[1]
        while (true) {
            var k = end
            while (k > 0 && isWordChar(t[k - 1])) k--
            if (k > 0 && t[k - 1] == '.' && k < end) {
                if (DIGITS.matches(t.substring(k, end))) break
                end = k - 1
                while (end > 0 && ws(t[end - 1])) end--
                continue
            }
            break
        }
        if (end > 0 && t[end - 1] == ')') {
            var depth = 0
            var k = end - 1
            while (k >= 0) {
                if (t[k] == ')') {
                    depth++
                } else if (t[k] == '(') {
                    depth--
                    if (depth == 0) break
                }
                k--
            }
            return if (k > 0) trailingIdentifier(t.substring(0, k)) else ""
        }
        var e2 = end
        while (e2 > 0 && isWordChar(t[e2 - 1])) e2--
        return if (e2 < end) t.substring(e2, end) else ""
    }

    private fun firstOperand(t: String): String {
        var i = 0
        while (i < t.length && ws(t[i])) i++
        val s = i
        while (i < t.length && isWordChar(t[i])) i++
        return if (i > s) t.substring(s, i) else ""
    }

    private fun splitTop(s: String): List<String> {
        val parts = ArrayList<String>()
        var depth = 0
        var start = 0
        for (i in s.indices) {
            val c = s[i]
            if (c == '(' || c == '[') {
                depth++
            } else if (c == ')' || c == ']') {
                depth--
            } else if (c == ',' && depth == 0) {
                parts += s.substring(start, i)
                start = i + 1
            }
        }
        parts += s.substring(start)
        return parts
    }

    private fun containsForIntInit(b: String): Boolean {
        var i = 0
        while (i + 3 <= b.length) {
            if (b[i] != 'f' || !b.startsWith("for", i)) {
                i++
                continue
            }
            if (i > 0 && isWordChar(b[i - 1])) {
                i++
                continue
            }
            var j = i + 3
            while (j < b.length && ws(b[j])) j++
            if (j >= b.length || b[j] != '(') {
                i++
                continue
            }
            j++
            while (j < b.length && ws(b[j])) j++
            if (b.startsWith("int", j) && !isWordChar(at(b, j + 3))) return true
            i++
        }
        return false
    }

    /** (type, names) or null. */
    private fun tryMatchDeclaration(line: String): Pair<String, List<String>>? {
        var i = 0
        val n = line.length
        while (i < n) {
            if (!isIdStart(line[i]) || (i > 0 && isWordChar(line[i - 1]))) {
                i++
                continue
            }
            var j = i
            while (j < n && isWordChar(line[j])) j++
            val word = line.substring(i, j)
            if (!isDeclType(word)) {
                i = j
                continue
            }
            var k = j
            while (k < n && ws(line[k])) k++
            if (k >= n || !isIdStart(line[k])) return null
            // Every declarator: `float a, b;`, `vec2 p = f(x, y), q;` (an initialiser is skipped up
            // to its top-level comma; review 2C-L1: only the first name was recorded).
            val names = ArrayList<String>()
            var p = k
            while (p < n && isIdStart(line[p])) {
                val s = p
                while (p < n && isWordChar(line[p])) p++
                val name = line.substring(s, p)
                while (p < n && ws(line[p])) p++
                // After a comma, `int b` or `in vec2 c` is a parameter list's next parameter, not a declarator.
                if (names.isNotEmpty() && ((p < n && isIdStart(line[p])) || isDeclType(name) || name in QUALIFIERS)) break
                names += name
                while (p < n && line[p] == '[') {
                    while (p < n && line[p] != ']') p++
                    p++
                    while (p < n && ws(line[p])) p++
                }
                if (p < n && line[p] == '=') {
                    p++
                    var depth = 0
                    while (p < n) {
                        val c = line[p]
                        if (c == '(' || c == '[') {
                            depth++
                        } else if (c == ')' || c == ']') {
                            if (depth == 0) break
                            depth--
                        } else if (depth == 0 && (c == ',' || c == ';')) {
                            break
                        }
                        p++
                    }
                }
                if (p >= n || line[p] != ',') break
                p++
                while (p < n && ws(line[p])) p++
            }
            return if (names.isEmpty()) null else word to names
        }
        return null
    }

    private class Fn(val name: String, val ret: String, val params: List<String>, val pnames: List<String>)

    private fun tryMatchFunction(line: String): Fn? {
        val s = rtrim(line)
        var i = 0
        while (i < s.length && isWordChar(s[i])) i++
        if (i == 0) return null
        val ret = s.substring(0, i)
        if (ret != "void" && !isFloatType(ret) && !isIntType(ret)) return null
        var p = i
        while (p < s.length && ws(s[p])) p++
        val nameStart = p
        while (p < s.length && isWordChar(s[p])) p++
        if (p == nameStart) return null
        val nameEnd = p
        while (p < s.length && ws(s[p])) p++
        if (p >= s.length || s[p] != '(') return null
        val close = s.lastIndexOf(')')
        if (close <= p) return null
        val after = trim(s.substring(close + 1))
        if (after.isNotEmpty() && after != "{") return null
        val params = ArrayList<String>()
        val pnames = ArrayList<String>()
        for (raw in s.substring(p + 1, close).split(",")) {
            val param = trim(raw)
            if (param.isEmpty()) continue
            var type: String? = null
            var pname: String? = null
            var k = 0
            while (k < param.length) {
                if (isIdStart(param[k])) {
                    val st = k
                    while (k < param.length && isWordChar(param[k])) k++
                    val word = param.substring(st, k)
                    if (isDeclType(word)) {
                        type = word
                        pname = null
                    } else if (word !in QUALIFIERS) {
                        pname = word
                    }
                    continue
                }
                if (param[k] == '[') {
                    while (k < param.length && param[k] != ']') k++
                    k++
                    continue
                }
                k++
            }
            if (pname == null) continue
            params += type ?: ""
            pnames += pname
        }
        return Fn(trim(s.substring(nameStart, nameEnd)), if (ret == "void") "" else ret, params, pnames)
    }

    private fun stripBracketSuffix(left0: String): String? {
        var left = left0
        if (left.isNotEmpty() && left[left.length - 1] == ']') {
            var k = left.length - 1
            var depth = 0
            while (k >= 0) {
                if (left[k] == ']') {
                    depth++
                } else if (left[k] == '[') {
                    depth--
                    if (depth == 0) break
                }
                k--
            }
            if (k < 0) return null
            left = rtrim(left.substring(0, k))
        }
        return left
    }

    private fun tryMatchDeclarationInit(beforeRaw: String): String? {
        val b = rtrim(beforeRaw)
        if (b.isEmpty() || b[b.length - 1] != '=') return null
        val left = stripBracketSuffix(rtrim(b.substring(0, b.length - 1))) ?: return null
        val nameEnd = left.length
        var nameStart = nameEnd
        while (nameStart > 0 && isWordChar(left[nameStart - 1])) nameStart--
        if (nameStart == nameEnd) return null
        val before = rtrim(left.substring(0, nameStart))
        val typeEnd = before.length
        var typeStart = typeEnd
        while (typeStart > 0 && isWordChar(before[typeStart - 1])) typeStart--
        if (typeStart == typeEnd) return null
        val type = before.substring(typeStart, typeEnd)
        return if (isDeclType(type) || type == "in" || type == "out") type else null
    }

    private val MEMBER = Regex("^([A-Za-z_]\\w*)[ \\t]*\\.[ \\t]*[A-Za-z_]\\w*$")

    private fun tryAssignmentTarget(b: String): String? {
        if (b.isEmpty() || b[b.length - 1] != '=') return null
        if (b.length >= 2 && "!=<>".indexOf(b[b.length - 2]) >= 0) return null
        var left = rtrim(b.substring(0, b.length - 1))
        var st = 0
        while (st < left.length && (left[st] == ' ' || left[st] == '\t')) st++
        left = stripBracketSuffix(left.substring(st)) ?: return null
        val m = MEMBER.find(left)
        if (m != null) return m.groupValues[1]
        val end = left.length
        var start = end
        while (start > 0 && isWordChar(left[start - 1])) start--
        if (start == end || isDigit(left[start])) return null
        return left.substring(start, end)
    }

    private val CMP = listOf("<=", ">=", "==", "!=")

    private fun endsWithArithOp(b: String): Boolean {
        if (b.isEmpty()) return false
        if (b.length >= 2 && b.substring(b.length - 2) in CMP) return true
        return "+-*/<>".indexOf(b[b.length - 1]) >= 0
    }

    private fun startsWithArithOp(a: String): Boolean {
        if (a.isEmpty()) return false
        if (a.length >= 2 && a.substring(0, 2) in CMP) return true
        return "+-*/<>".indexOf(a[0]) >= 0
    }

    private fun trimTrailingArithOp(b: String): String {
        if (b.length >= 2 && b.substring(b.length - 2) in CMP) return b.substring(0, b.length - 2)
        if (b.isNotEmpty() && "+-*/<>".indexOf(b[b.length - 1]) >= 0) return b.substring(0, b.length - 1)
        return b
    }

    private fun trimLeadingArithOp(a: String): String {
        if (a.length >= 2 && a.substring(0, 2) in CMP) return a.substring(2)
        if (a.isNotEmpty() && "+-*/<>".indexOf(a[0]) >= 0) return a.substring(1)
        return a
    }
}
