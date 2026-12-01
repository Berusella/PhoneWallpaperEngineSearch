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
}
