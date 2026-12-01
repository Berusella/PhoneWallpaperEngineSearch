package weworkshop.mpkg

import weworkshop.mpkg.MiniJson.obj
import weworkshop.mpkg.MiniJson.str
import java.util.regex.Pattern

/**
 * A cheap, static guess whether a scene does heavy work for every pixel: a HEURISTIC, not a
 * measurement. It flags a fragment shader with a loop that runs at least [MIN_ITERATIONS] times
 * (a constant bound) and does texture reads or many function calls per round, when that shader
 * runs as an effect on a full-screen layer. Ray-marching effects look like this; on a phone such
 * as the Adreno 512 they can be far too slow, and no conversion can change that. Loops whose
 * bound isn't a plain number (a uniform, a computed value) are not judged.
 */
object HeavyShader {
    const val MIN_ITERATIONS = 32
    const val MIN_CALLS = 6
    const val NOTE = "This scene does heavy work for every pixel and may run slowly on this phone."

    private val FOR = Pattern.compile("\\bfor\\s*\\(")
    private val DEFINE = Pattern.compile("(?m)^[ \\t]*#[ \\t]*define[ \\t]+(\\w+)[ \\t]+\\(?([0-9.]+)\\)?[ \\t]*$")
    private val CONST = Pattern.compile("\\bconst\\s+(?:float|int|uint)\\s+(\\w+)\\s*=\\s*([0-9.]+)\\s*;")
    private val COND = Pattern.compile("^\\s*(\\w+)\\s*(<=|<)\\s*(\\w+(?:\\.\\d*)?)\\s*$")
    private val INIT = Pattern.compile("=\\s*([0-9.]+)\\s*$")
    private val STEP = Pattern.compile("\\+=\\s*([0-9.]+)")
    private val SAMPLE = Pattern.compile("\\b(?:texSample2D|texSample2DLod|texture2D|texture2DLod|texture2DProj|texture|textureLod|textureCube)\\s*\\(")
    private val CALL = Pattern.compile("\\b([A-Za-z_]\\w*)\\s*\\(")
    private val NOT_CALLS = setOf(
        "if", "for", "while", "return", "switch",
        "float", "int", "uint", "bool", "vec2", "vec3", "vec4", "ivec2", "ivec3", "ivec4", "bvec2", "bvec3", "bvec4",
        "mat2", "mat3", "mat4", "CAST2", "CAST3", "CAST4",
    )

    /** What made a shader heavy, for the log; null when it isn't. */
    data class Finding(val iterations: Int, val samples: Int, val calls: Int)

    /** A loop header `for (...)` longer than this, or a body longer than [MAX_BODY], is not judged (bounds the work per loop). */
    const val MAX_HEADER = 1024
    const val MAX_BODY = 16 * 1024

    /** The heaviest qualifying loop of a fragment shader's [text], or null. [check] runs per loop and may throw to cancel. */
    @JvmOverloads
    fun heavyLoop(text: String, check: () -> Unit = {}): Finding? {
        val code = withoutComments(text)
        val consts = HashMap<String, Double>()
        for (p in listOf(DEFINE, CONST)) {
            val m = p.matcher(code)
            // A name defined in several #if branches (a quality combo) counts with its smallest value.
            while (m.find()) m.group(2).toDoubleOrNull()?.let { v -> consts[m.group(1)] = minOf(v, consts[m.group(1)] ?: v) }
        }
        var best: Finding? = null
        val f = FOR.matcher(code)
        while (f.find()) {
            check()
            val open = f.end() - 1
            val close = matching(code, open, '(', ')', MAX_HEADER) ?: continue
            val parts = code.substring(open + 1, close).split(';')
            if (parts.size != 3) continue
            val c = COND.matcher(parts[1])
            if (!c.find()) continue
            val bound = c.group(3).let { it.toDoubleOrNull() ?: consts[it] } ?: continue
            val start = INIT.matcher(parts[0]).let { if (it.find()) it.group(1).toDoubleOrNull() ?: 0.0 else 0.0 }
            val step = STEP.matcher(parts[2]).let { if (it.find()) it.group(1).toDoubleOrNull() ?: 1.0 else 1.0 }.takeIf { it > 0 } ?: continue
            var iterations = Math.ceil((bound - start) / step).toInt()
            if (c.group(2) == "<=") iterations++
            if (iterations < MIN_ITERATIONS) continue
            var b = close + 1
            while (b < code.length && code[b].isWhitespace()) b++
            val body = if (b < code.length && code[b] == '{') {
                code.substring(b, (matching(code, b, '{', '}', MAX_BODY) ?: continue) + 1)
            } else {
                code.substring(b, code.indexOf(';', b).let { if (it < 0) code.length else it })
            }
            var samples = 0
            val s = SAMPLE.matcher(body)
            while (s.find()) samples++
            var calls = 0
            val k = CALL.matcher(body)
            while (k.find()) if (k.group(1) !in NOT_CALLS) calls++
            if (samples >= 1 || calls >= MIN_CALLS) {
                val found = Finding(iterations, samples, calls)
                if (best == null || found.iterations > best.iterations) best = found
            }
        }
        return best
    }

    private fun withoutComments(s: String): String {
        val mask = GlslText.commentMask(s)
        val c = s.toCharArray()
        for (i in c.indices) if (mask[i] && c[i] != '\n') c[i] = ' '
        return String(c)
    }

    private fun matching(s: String, open: Int, o: Char, c: Char, max: Int): Int? {
        var depth = 0
        for (i in open until minOf(s.length, open + max)) {
            if (s[i] == o) depth++ else if (s[i] == c && --depth == 0) return i
        }
        return null
    }

    /**
     * The fragment shader entries (`shaders/....frag`) that run as effects on a full-screen layer
     * of [sceneJson]. [read] gives a package entry's text by name (null when the package doesn't
     * have it, e.g. Wallpaper Engine's own effects). A layer counts as full-screen when it is a
     * composition or full-screen layer, or covers at least 90 % of the scene in both directions.
     * Passes that render into a reduced buffer (an fbo with "scale" 2 or more) don't count.
     *
     * Each effect and material file is read and parsed at most once (the result is a set, so a
     * second reference adds nothing). At most [MAX_FILES] files and [MAX_PARSED_CHARS] characters
     * are parsed and at most [MAX_PASSES] passes looked at; past any of these the check just sees
     * less. [check] runs per object, effect reference, pass and parsed file, and may throw to
     * cancel (review 2C-M1).
     */
    fun fullScreenFragments(sceneJson: String, check: () -> Unit, read: (String) -> String?): Set<String> {
        val root = MiniJson.parseOrNull(sceneJson) as? Map<*, *> ?: return emptySet()
        val proj = (root["general"] as? Map<*, *>)?.get("orthogonalprojection") as? Map<*, *>
        val pw = (proj.obj("width") as? MiniJson.Num)?.text?.toDoubleOrNull()
        val ph = (proj.obj("height") as? MiniJson.Num)?.text?.toDoubleOrNull()
        val out = LinkedHashSet<String>()
        val seenEffects = HashSet<String>()
        val seenMaterials = HashSet<String>()
        var parsed = 0
        var parsedChars = 0L
        var passes = 0
        fun parse(name: String): Any? {
            check()
            if (parsed >= MAX_FILES || parsedChars >= MAX_PARSED_CHARS) return null
            val text = read(name) ?: return null
            parsed++
            parsedChars += text.length
            return MiniJson.parseOrNull(text)
        }
        for (o in root["objects"] as? List<*> ?: emptyList<Any?>()) {
            check()
            val effects = (o as? Map<*, *>)?.get("effects") as? List<*> ?: continue
            if (!fullScreen(o, pw, ph)) continue
            for (e in effects) {
                check()
                val file = e.str("file") ?: continue
                if (!seenEffects.add(file)) continue
                val effect = parse(file) ?: continue
                val reduced = (effect.obj("fbos") as? List<*>).orEmpty()
                    .filter { ((it.obj("scale") as? MiniJson.Num)?.text?.toDoubleOrNull() ?: 1.0) >= 2.0 }
                    .mapNotNull { it.str("name") }.toSet()
                for (pass in effect.obj("passes") as? List<*> ?: emptyList<Any?>()) {
                    check()
                    if (++passes > MAX_PASSES) return out
                    // A pass into a half- or quarter-size buffer is not per screen pixel.
                    if (pass.str("target")?.let { it in reduced } == true) continue
                    val material = pass.str("material") ?: continue
                    if (!seenMaterials.add(material)) continue
                    val mat = parse(material) ?: continue
                    for (mp in mat.obj("passes") as? List<*> ?: emptyList<Any?>()) {
                        val shader = mp.str("shader") ?: continue
                        out += "shaders/$shader.frag"
                    }
                }
            }
        }
        return out
    }

    /** As above, without a cancel check. */
    fun fullScreenFragments(sceneJson: String, read: (String) -> String?): Set<String> = fullScreenFragments(sceneJson, {}, read)

    /** Bounds of [fullScreenFragments]: real scenes use a few dozen effect and material files and passes. */
    const val MAX_FILES = 512
    const val MAX_PASSES = 4096
    const val MAX_PARSED_CHARS = 16L * 1024 * 1024

    private fun fullScreen(o: Map<*, *>, pw: Double?, ph: Double?): Boolean {
        if (o.obj("fullscreen") == true) return true
        val image = o.str("image")?.lowercase() ?: ""
        if ("fullscreenlayer" in image || "projectlayer" in image || "compositelayer" in image) return true
        val size = o.str("size")?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toDoubleOrNull() } ?: return false
        if (size.size < 2 || pw == null || ph == null || pw <= 0 || ph <= 0) return false
        return size[0] >= 0.9 * pw && size[1] >= 0.9 * ph
    }
}
