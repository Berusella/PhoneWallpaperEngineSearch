package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Valid GLSL ES that the shader rules used to break (review 1-C), as minimal synthetic snippets.
 * Each must come out unchanged, or changed only where the old rule was right.
 */
class ShaderReviewTest {
    private fun patch(s: String) = ShaderPatcher.patch(s.toByteArray(Charsets.ISO_8859_1), stage = ShaderStage.FRAGMENT)
    private fun text(r: ShaderPatchResult) = String(r.bytes, Charsets.ISO_8859_1)

    // C-M1: a float literal with a signed exponent is one token.
    @Test
    fun signedExponentLiteralsStayWhole() {
        val src = "uniform float s;\nvoid main() {\n\tfloat d = s;\n\tfloat a = max(d, 1.0e-4);\n\tvec3 c = vec3(1.0e-3);\n" +
            "\tfloat e = 1.5e-3 * s;\n\tfloat f = 2.5E+2 + d;\n\tfloat g = 1.e3 * s;\n\tfloat ok = 1e-4 * s;\n}\n"
        val r = patch(src)
        assertEquals(src, text(r))
        assertEquals(0, r.edits)
    }

    @Test
    fun anIntegerNextToAnExponentLiteralStillGetsItsPoint() {
        val src = "uniform float s;\nvoid main() {\n\tfloat a = max(s, 1.0e-4) * 2;\n}\n"
        assertEquals(src.replace("* 2;", "* 2.0;"), text(patch(src)))
    }

    // C-M2: int variables whose names start with a built-in's name stay int.
    @Test
    fun intNamesLikeBuiltinsStayInt() {
        val src = "void main() {\n\tint steps = 8;\n\tint mode = 1;\n\tint maxIter = 4;\n\tint i = 0;\n" +
            "\tfloat t = float(i) / float(steps - 1);\n\tif (mode == 1) { t = 0.5; }\n\tif (i == maxIter - 1) { t = 1.0; }\n" +
            "\tint idx = steps * 2;\n\tint q = steps + 1;\n}\n"
        val r = patch(src)
        assertEquals(src, text(r))
        assertEquals(0, r.edits)
    }

    @Test
    fun undeclaredNamesOnlyCountWhenTheyAreBuiltins() {
        // maxSteps comes from a #define (an int); max( is the built-in.
        val src = "#define maxSteps 64\nuniform float s;\nvoid main() {\n\tint i = 0;\n\tfloat t = float(maxSteps - 1);\n\tfloat u = max(s, 0.5) * 2;\n}\n"
        assertEquals(src.replace("* 2;", "* 2.0;"), text(patch(src)))
    }

    @Test
    fun intDeclarationInitialiserStaysInt() {
        // The type table is file-wide and `n` is a float parameter first, but this target is an int.
        val src = "float halve(float n) { return n * 0.5; }\nvoid main() {\n\tint n = 4;\n\tint k = n * 2;\n}\n"
        val r = patch(src)
        assertEquals(src, text(r))
    }

    @Test
    fun declarationsInBlockCommentsAreIgnored() {
        val src = "/*\nfloat k;\n*/\nvoid main() {\n\tint k = 3;\n\tint j = k + 1;\n\tint m = k * 2;\n}\n"
        val r = patch(src)
        assertEquals(src, text(r))
    }

    @Test
    fun floatVariablesStillGetTheirPoint() {
        val src = "uniform float feather;\nvoid main() {\n\tfloat c = feather * 2;\n\tvec2 v = vec2(feather, 1);\n\tfloat m = mix(feather, 0, 0.5);\n}\n"
        val out = text(patch(src))
        assertEquals(src.replace("feather * 2;", "feather * 2.0;").replace("mix(feather, 0, 0.5)", "mix(feather, 0.0, 0.5)"), out)
    }

    // C-M3: the light-rays rule only for the stock shader.
    @Test
    fun sampleCountInAnotherShaderIsLeftAlone() {
        val src = "const int sampleCount = 16;\nvoid main() {\n\tfloat acc = 0.0;\n\tfor (int i = 0; i < sampleCount; i++) {\n\t\tacc += 1.0;\n\t}\n" +
            "\tgl_FragColor = vec4(acc / float(sampleCount));\n}\n"
        val r = patch(src)
        assertEquals(src, text(r))
        assertEquals(0, r.edits)
    }

    // C-L11: continuation lines of a #define are preprocessor text, left as written.
    @Test
    fun defineContinuationLinesAreLeftAlone() {
        val src = "uniform float x;\n#define FOO(v) \\\n\tmax(v, 1) \\\n\t+ v * 2\nvoid main() { float y = x * 2; }\n"
        assertEquals(src.replace("x * 2;", "x * 2.0;"), text(patch(src)))
    }

    @Test
    fun theStockLightRaysShaderStillGetsTheRule() {
        val r = patch(ShaderExtCases.GODRAYS_FRAG_IN)
        assertEquals(ShaderExtCases.GODRAYS_FRAG_OUT, text(r))
    }
}
