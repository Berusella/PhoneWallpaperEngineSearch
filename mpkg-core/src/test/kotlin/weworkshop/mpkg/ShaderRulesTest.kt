package weworkshop.mpkg

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shader rules against before/after text. The expected output was produced by the reference
 * Converter.java (the one whose shader edits worked on the phone) for these same synthetic inputs.
 */
class ShaderRulesTest {
    private fun patch(s: String) = ShaderPatcher.patch(s.toByteArray(Charsets.ISO_8859_1))
    private fun text(r: ShaderPatchResult) = String(r.bytes, Charsets.ISO_8859_1)

    private val before = """
        uniform float feather;
        uniform sampler2D g_Texture1;
        varying vec3 v_TexCoord;
        #define COUNT 4
        #define EDGE 0.5
        // a comment: 1 + feather
        void main() {
        	float a = smoothstep(feather, 0, v_TexCoord.x);
        	float b = step(0, v_TexCoord.y);
        	v_TexCoord.z = 0;
        	float arr[3];
        	arr[2] = feather;
        	int n = COUNT;
        	int k = 2;
        	ivec2 p = ivec2(1, 2);
        	for (int i = 0; i < 10; i++) { a += 1; }
        	float c = feather * 2;
        	float d = 3;
        	gl_FragColor = vec4(a, b, 1, 1);
        }
    """.trimIndent() + "\n"

    @Test
    fun intLiteralRuleMatchesTheReference() {
        val r = patch(before)
        val expected = before
            .replace("smoothstep(feather, 0, v_TexCoord.x)", "smoothstep(feather, 0.0, v_TexCoord.x)")
            .replace("step(0, v_TexCoord.y)", "step(0.0, v_TexCoord.y)")
            .replace("v_TexCoord.z = 0;", "v_TexCoord.z = 0.0;")
            .replace("feather * 2;", "feather * 2.0;")
            .replace("float d = 3;", "float d = 3.0;")
        assertEquals(expected, text(r))
        assertEquals(5, r.edits)
        assertEquals(mapOf("int-literal" to 5), r.fired)
    }

    @Test
    fun leavesIntContextsAlone() {
        val r = text(patch(before))
        for (line in listOf(
            "#define COUNT 4", "#define EDGE 0.5", "// a comment: 1 + feather", "float arr[3];", "arr[2] = feather;",
            "int n = COUNT;", "int k = 2;", "ivec2 p = ivec2(1, 2);", "for (int i = 0; i < 10; i++) { a += 1; }", "vec4(a, b, 1, 1)",
        )) {
            assertEquals("untouched: $line", true, r.contains(line))
        }
    }

    @Test
    fun singleCases() {
        assertEquals(
            "uniform float f;\nvoid main() { float x = smoothstep(f, 0.0, 1.0); }\n",
            text(patch("uniform float f;\nvoid main() { float x = smoothstep(f, 0, 1.0); }\n")),
        )
        assertEquals("float x;\nvoid main() { x = step(0.0, x); }\n", text(patch("float x;\nvoid main() { x = step(0, x); }\n")))
        assertEquals("varying vec3 v_TexCoord;\nv_TexCoord.z = 0.0;\n", text(patch("varying vec3 v_TexCoord;\nv_TexCoord.z = 0;\n")))
    }

    @Test
    fun commonBlurRedefinition() {
        val src = "uniform sampler2D g_Texture0; // {\"hidden\":true}\r\nuniform vec2 g_TexelSize;\r\n#include \"common_blur.h\"\r\n" +
            "void main() {\r\n\tgl_FragColor = blur13(v_TexCoord, g_TexelSize);\r\n}\r\n"
        val r = patch(src)
        val expected = " // {\"hidden\":true}\r\nuniform vec2 g_TexelSize;\r\nuniform sampler2D g_Texture0;\r\n#include \"common_blur.h\"\r\n" +
            "void main() {\r\n\tgl_FragColor = blur13(v_TexCoord, g_TexelSize);\r\n}\r\n"
        assertEquals(expected, text(r))
        assertEquals(1, r.edits)
        assertEquals(mapOf("common-blur" to 1), r.fired)
    }

    @Test
    fun commonBlurOnlyWithTheInclude() {
        val src = "uniform sampler2D g_Texture0; // {\"hidden\":true}\nvoid main() {}\n"
        assertEquals(0, patch(src).edits)
    }

    @Test
    fun unchangedFilesKeepTheirBytes() {
        val src = "// é ü\r\nvoid main() {\n\tgl_FragColor = vec4(1.0);\r\n}\n".toByteArray(Charsets.ISO_8859_1)
        val r = ShaderPatcher.patch(src)
        assertEquals(0, r.edits)
        assertArrayEquals(src, r.bytes)
    }

    @Test
    fun rulesAreNamedAndOrdered() {
        assertEquals(listOf("int-literal", "common-blur"), ShaderPatcher.RULES.take(2).map { it.name })
    }
}
