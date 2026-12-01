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

    // Review 2-C: inputs the converter before review 1 patched right must be patched again.

    // 2C-M2: a bool (or a conditional int) initialiser compares floats; its int literals need the point.
    @Test
    fun conditionInitialisersStillGetTheirPoint() {
        val src = "uniform float t;\nvoid main() {\n\tbool b = t > 0;\n\tbool c = t * 2 > 1.0;\n\tbool d = mod(t, 2.0) > 0;\n" +
            "\tfloat ok = t * 2;\n\tif (t > 0) { }\n\tint n = t > 0 ? 1 : 2;\n\tint m = t * 2.0 >= 1 ? 1 : 0;\n}\n"
        val want = "uniform float t;\nvoid main() {\n\tbool b = t > 0.0;\n\tbool c = t * 2.0 > 1.0;\n\tbool d = mod(t, 2.0) > 0.0;\n" +
            "\tfloat ok = t * 2.0;\n\tif (t > 0.0) { }\n\tint n = t > 0.0 ? 1 : 2;\n\tint m = t * 2.0 >= 1.0 ? 1 : 0;\n}\n"
        assertEquals(want, text(patch(src)))
    }

    @Test
    fun intArithmeticInitialisersStayInt() {
        // `n` is a float elsewhere in the file (file-wide table), but these initialisers are int arithmetic, shifts included.
        val src = "uniform float n;\nvoid main() {\n\tint k = n * 2;\n\tint s = n << 2;\n\tint q = 3 + n;\n\tbool z = 2 > 1;\n}\n"
        val r = patch(src)
        assertEquals(src, text(r))
        assertEquals(0, r.edits)
    }

    // 2C-L1: float built-ins the reference's prefixes covered, and every declarator of a declaration.
    @Test
    fun hyperbolicAndOtherFloatBuiltins() {
        val src = "uniform float x;\nuniform mat3 m;\nuniform vec3 n;\nvoid main() {\n\tfloat v = 0.0;\n" +
            "\tv = sinh(x) * 2;\n\tv = cosh(x) + 1;\n\tv = asinh(x) * 2;\n\tv = acosh(x) * 2;\n\tv = atanh(x) * 2;\n" +
            "\tvec3 c = vec3(1.0) / (1 + cosh(x));\n\tv = roundEven(x) * 2;\n\tvec3 w = CAST3X3(m) * 2;\n" +
            "\tmat3 a = matrixCompMult(m, m) * 2;\n\tmat3 b = mat3x3(m) * 2;\n}\n"
        val out = text(ShaderPatcher.patch(src.toByteArray(Charsets.ISO_8859_1), listOf(IntLiteralRule), ShaderStage.FRAGMENT))
        val want = src.replace(") * 2;", ") * 2.0;").replace(") + 1;", ") + 1.0;").replace("(1 + cosh", "(1.0 + cosh")
        assertEquals(want, out)
        // tanh too, before the tanh rule renames it.
        val t = "uniform float x;\nvoid main() {\n\tfloat v = tanh(x) * 2;\n}\n"
        assertEquals(t.replace("* 2;", "* 2.0;"), text(ShaderPatcher.patch(t.toByteArray(Charsets.ISO_8859_1), listOf(IntLiteralRule), ShaderStage.FRAGMENT)))
    }

    @Test
    fun everyDeclaratorIsRecorded() {
        val src = "void main() {\n\tfloat minV, maxV;\n\tfloat r = 0.5;\n\tr = r + maxV * 2;\n\tr = r + minV * 2;\n" +
            "\tvec2 p = vec2(0.0, 1.0), q;\n\tfloat aa = 1.0, bb = 2.0;\n\tr = q.x * 2;\n\tr = bb * 2;\n" +
            "\tint i = 1, j = 2;\n\tint k = j * 2;\n}\n"
        val want = src.replace("maxV * 2;", "maxV * 2.0;").replace("minV * 2;", "minV * 2.0;")
            .replace("q.x * 2;", "q.x * 2.0;").replace("bb * 2;", "bb * 2.0;")
        assertEquals(want, text(patch(src)))
    }

    @Test
    fun textureSizeStaysInt() {
        val src = "uniform sampler2D s;\nvoid main() {\n\tivec2 sz = textureSize(s, 0) * 2;\n}\n"
        assertEquals(src, text(patch(src)))
    }

    // 2C-L2: a literal that starts with its point keeps its signed exponent.
    @Test
    fun leadingPointExponentLiteralsStayWhole() {
        val src = "uniform float s;\nvoid main() {\n\tfloat e = .5e-3 * s;\n\tfloat f = s + .5e-3 * s;\n\tfloat g = .5 * s;\n\tfloat h = .5E+2 * s + 2;\n}\n"
        val r = patch(src)
        assertEquals(src.replace("s + 2;", "s + 2.0;"), text(r))
        assertEquals(1, r.edits)
    }
}
