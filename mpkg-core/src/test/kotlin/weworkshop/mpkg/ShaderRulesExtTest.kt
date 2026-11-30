package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.mpkg.ShaderExtCases as C

/**
 * The rules added in revision 2 against minimal synthetic shaders (ShaderExtCases). Expected texts
 * are what the experiment's Converter2.java (whose files compiled on the phone) made of the same
 * inputs, run through the whole rule list as the converter does.
 */
class ShaderRulesExtTest {
    private fun patch(s: String, stage: ShaderStage) = ShaderPatcher.patch(s.toByteArray(Charsets.ISO_8859_1), stage = stage)
    private fun text(r: ShaderPatchResult) = String(r.bytes, Charsets.ISO_8859_1)
    private fun check(input: String, expected: String, stage: ShaderStage, fired: Map<String, Int>) {
        val r = patch(input, stage)
        assertEquals(expected, text(r))
        assertEquals(fired, r.fired)
    }

    @Test
    fun ruleOrder() {
        assertEquals(
            listOf("int-literal", "common-blur", "sample-keyword", "godrays-samples", "float-suffix", "mix-truncation", "builtin-redef", "frag-position", "tanh"),
            ShaderPatcher.RULES.map { it.name },
        )
    }

    @Test
    fun sampleKeyword() = check(C.SAMPLE_FRAG_IN, C.SAMPLE_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("sample-keyword" to 2))

    @Test
    fun sampleKeywordLeavesIdentifiersCommentsAndIncludesAlone() {
        val src = "#include \"sample_lib.h\"\nuniform float samples; // sample\nvoid main() { float texSample = samples; }\n"
        assertEquals(0, patch(src, ShaderStage.FRAGMENT).edits)
    }

    @Test
    fun godraysSamples() = check(C.GODRAYS_FRAG_IN, C.GODRAYS_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("godrays-samples" to 4))

    @Test
    fun godraysOnlyTheExactLines() {
        val src = "void main() {\n\tconst int steps = 30;\n\tfor (int i = 0; i < steps; ++i) {}\n}\n"
        assertEquals(0, patch(src, ShaderStage.FRAGMENT).edits)
    }

    @Test
    fun floatSuffix() = check(C.SUFFIX_VERT_IN, C.SUFFIX_VERT_OUT, ShaderStage.VERTEX, mapOf("float-suffix" to 2))

    @Test
    fun floatSuffixNegatives() {
        // identifiers, hex and exponents keep their letters
        val src = "void main() {\n\tfloat f0f = 1.0;\n\tint h = 0x1f;\n\tfloat e = 1.5e2;\n\tgl_FragColor = vec4(f0f, e, 0.0, 1.0);\n}\n"
        assertEquals(0, patch(src, ShaderStage.FRAGMENT).edits)
    }

    @Test
    fun mixTruncation() = check(C.MIX_FRAG_IN, C.MIX_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("mix-truncation" to 1))

    @Test
    fun mixTruncationOnlyForVec4() {
        // the same shape with a vec3 is valid GLSL ES: untouched (Converter2 counted it but changed nothing)
        val r = patch(C.MIXNEG_FRAG_IN, ShaderStage.FRAGMENT)
        assertEquals(C.MIXNEG_FRAG_OUT, text(r))
        assertEquals(C.MIXNEG_FRAG_IN, text(r))
        assertEquals(0, r.edits)
    }

    @Test
    fun builtinRedefinition() = check(C.FRACT_FRAG_IN, C.FRACT_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("builtin-redef" to 1))

    @Test
    fun builtinRedefinitionWithItsOwnBodyIsLeftAlone() {
        val r = patch(C.FRACTNEG_FRAG_IN, ShaderStage.FRAGMENT)
        assertEquals(C.FRACTNEG_FRAG_OUT, text(r))
        assertEquals(0, r.edits)
    }

    @Test
    fun fragPosition() = check(C.POSITION_FRAG_IN, C.POSITION_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("frag-position" to 1))

    @Test
    fun glPositionInAVertexShaderStays() {
        val r = patch(C.POSITION_VERT_IN, ShaderStage.VERTEX)
        assertEquals(C.POSITION_VERT_OUT, text(r))
        assertEquals(0, r.edits)
        // unknown stage: not touched either
        assertEquals(0, patch(C.POSITION_FRAG_IN, ShaderStage.OTHER).edits)
    }

    @Test
    fun tanh() = check(C.TANH_FRAG_IN, C.TANH_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("tanh" to 2))

    @Test
    fun ownTanhIsLeftAlone() {
        // Converter2 renamed the shader's own tanh() too and then added a second _we_tanh(float):
        // a redefinition. This rule leaves such a shader alone.
        assertFalse(C.TANHOWN_FRAG_IN == C.TANHOWN_FRAG_OUT)
        assertEquals(0, patch(C.TANHOWN_FRAG_IN, ShaderStage.FRAGMENT).edits)
    }

    @Test
    fun tanhWithoutAFunctionIsLeftAlone() {
        assertEquals(0, TanhRule.apply("#define GLOW(x) tanh(x)\n").second)
    }

    @Test
    fun rayMarchPatternWithCrlf() =
        check(C.PILLAR_FRAG_IN, C.PILLAR_FRAG_OUT, ShaderStage.FRAGMENT, mapOf("builtin-redef" to 1, "frag-position" to 1, "tanh" to 1))

    @Test
    fun stageFromName() {
        assertEquals(ShaderStage.FRAGMENT, ShaderStage.of("shaders/a/B.FRAG"))
        assertEquals(ShaderStage.VERTEX, ShaderStage.of("shaders/a/b.vert"))
        assertEquals(ShaderStage.OTHER, ShaderStage.of("shaders/a/b.h"))
    }

    @Test
    fun heavyLoopIsFound() {
        val march = "uniform float g_Time;\nvarying vec2 v_TexCoord;\nvoid main() {\n\tvec3 c = vec3(0.0);\n\tfloat t = 0.1;\n" +
            "\tfor (float i = 0.0; i < 100.0; i++) {\n\t\tvec3 p = vec3(v_TexCoord, 1.0) * t;\n" +
            "\t\tfloat d = abs(length(cos(p.xz + g_Time)) - 0.2) + 0.01;\n" +
            "\t\tc += mix(vec3(1.0, 0.0, 0.7), vec3(0.0, 0.0, 1.0), smoothstep(-1.0, 1.0, sin(p.y))) / d;\n\t\tt += d;\n\t}\n" +
            "\tgl_FragColor = vec4(c * 0.001, 1.0);\n}\n"
        assertEquals(HeavyShader.Finding(100, 0, 6), HeavyShader.heavyLoop(march))
        // fewer calls per round: not heavy
        assertNull(HeavyShader.heavyLoop(march.replace("smoothstep(-1.0, 1.0, sin(p.y))", "0.5")))
        // texture reads in a long loop
        val blur = "uniform sampler2D g_Texture0;\nvarying vec2 v_TexCoord;\n#define STEPS 48\nvoid main() {\n\tvec4 c = vec4(0.0);\n" +
            "\tfor (int i = 0; i < STEPS; i++) c += texSample2D(g_Texture0, v_TexCoord + vec2(float(i) * 0.001, 0.0));\n\tgl_FragColor = c / 48.0;\n}\n"
        assertEquals(HeavyShader.Finding(48, 1, 1), HeavyShader.heavyLoop(blur))
    }

    @Test
    fun lightLoopsAreNotHeavy() {
        // short loop, uniform bound, long loop with little work, a loop inside a comment
        assertNull(HeavyShader.heavyLoop(C.GODRAYS_FRAG_IN))
        assertNull(HeavyShader.heavyLoop("uniform float n;\nvoid main() { float a = 0.0; for (float i = 0.0; i < n; i++) { a += sin(i); } gl_FragColor = vec4(a); }\n"))
        assertNull(HeavyShader.heavyLoop("void main() { float a = 0.0; for (int i = 0; i < 200; i++) { a += 0.5; } gl_FragColor = vec4(a); }\n"))
        assertNull(HeavyShader.heavyLoop("// for (int i = 0; i < 200; i++) { texture2D(t, v); }\nvoid main() { gl_FragColor = vec4(1.0); }\n"))
        assertNull(HeavyShader.heavyLoop(C.TANH_FRAG_IN))
    }

    @Test
    fun qualityBranchesCountWithTheSmallestValue() {
        val src = "uniform sampler2D g_Texture0;\nvarying vec2 v;\nvoid main() {\n#if SAMPLES == 0\n\tconst float count = 30.0;\n#endif\n#if SAMPLES == 1\n" +
            "\tconst float count = 50.0;\n#endif\n\tvec4 a = vec4(0.0);\n\tfor (float i = 0.0; i < count; ++i) { a += texSample2D(g_Texture0, v); }\n\tgl_FragColor = a;\n}\n"
        assertNull(HeavyShader.heavyLoop(src))
        assertEquals(50, HeavyShader.heavyLoop(src.replace("30.0", "64.0"))!!.iterations)
    }
}
