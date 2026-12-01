package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** C-M5: crafted input must not stall the single conversion worker, and Cancel must reach the long loops. */
class WorkBoundsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun ms(block: () -> Unit): Long {
        val t0 = System.nanoTime()
        block()
        return (System.nanoTime() - t0) / 1_000_000
    }

    @Test
    fun aVeryLongLineSkipsTheShaderRules() {
        val line = "uniform float x;\nvoid main() { float y = " + "x*2+".repeat(16_000) + "1.0; }\n"
        var r: ShaderPatchResult? = null
        val t = ms { r = ShaderPatcher.patch(line.toByteArray(Charsets.ISO_8859_1), stage = ShaderStage.FRAGMENT) }
        assertNotNull(r!!.skipped)
        assertEquals(0, r!!.edits)
        assertTrue("took $t ms", t < 2000)
    }

    @Test
    fun aVeryLargeFileSkipsTheShaderRules() {
        val src = ("void main() { float y = 1.0; }\n").repeat(10_000).toByteArray()
        val r = ShaderPatcher.patch(src, stage = ShaderStage.FRAGMENT)
        assertTrue(src.size > ShaderPatcher.MAX_FILE)
        assertNotNull(r.skipped)
        assertSame(src, r.bytes)
    }

    @Test
    fun normalShadersAreNotSkipped() {
        assertNull(ShaderPatcher.patch(Fixtures.SHADER_FRAG.toByteArray(), stage = ShaderStage.FRAGMENT).skipped)
    }

    @Test
    fun heavyScanIsBounded() {
        val t = ms { HeavyShader.heavyLoop("for(".repeat(60_000)) }
        assertTrue("took $t ms", t < 3000)
    }

    @Test
    fun cancelReachesTheShaderRulesAndTheHeavyScan() {
        val src = "uniform float x;\n" + "void f() { float y = x * 2; }\n".repeat(200)
        var calls = 0
        val stop = { if (++calls > 50) throw ConvertCancelledException() }
        try {
            ShaderPatcher.patch(src.toByteArray(), stage = ShaderStage.FRAGMENT, check = stop)
            fail("not cancelled")
        } catch (e: ConvertCancelledException) {
            // expected
        }
        calls = 0
        val loops = "void main() { float a = 0.0;\n" + "for (int i = 0; i < 64; i++) { a += texture2D(t, v).r; }\n".repeat(200) + "}\n"
        try {
            HeavyShader.heavyLoop(loops, stop)
            fail("not cancelled")
        } catch (e: ConvertCancelledException) {
            // expected
        }
    }

    @Test
    fun hugeNumberTokensAreNotRead() {
        val json = "{\"v\":" + "9".repeat(400_000) + "}"
        var parsed: Any? = Unit
        val t = ms { parsed = MiniJson.parseOrNull(json) }
        assertNull(parsed)
        assertTrue("took $t ms", t < 2000)
        assertNotNull(MiniJson.parseOrNull("{\"v\":0.30000001192092896,\"w\":-1.5e-07}"))
        // bake leaves such a scene alone, quickly
        val scene = "{\"a\":{\"user\":\"p\",\"value\":" + "1".repeat(400_000) + "}}"
        val r = UserValues.bake(scene.toByteArray(), "{\"general\":{\"properties\":{\"p\":{\"value\":2}}}}".toByteArray())
        assertEquals(0, r.changes.size)
    }

    @Test
    fun aHugeShaderEntryIsCopiedUnreadWithANote() {
        val big = ("void main() { float y = 1.0; }\n").repeat(10_000).toByteArray()
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("shaders/effects/big.frag" to big))
        val r = SceneConverter.convert(dir, File(tmp.root, "o.mpkg"), File(tmp.root, "work"), ConvertOptions(decodedOnHeap = true), ImageIoDecoder())
        assertTrue(r.notes.toString(), r.notes.any { it.contains("too large to adjust") })
        assertTrue(java.util.Arrays.equals(big, Fixtures.readMpkg(r.out).second["shaders/effects/big.frag"]))
    }

    // Review 2C-M1: effect and material JSON is parsed once per file, the passes looked at are
    // capped, and Cancel reaches the loop. Asserted on the work done, not on time.
    @Test
    fun fullScreenFragmentsParsesEachFileOnce() {
        val effect = "{\"passes\":[" + (1..200).joinToString(",") { "{\"material\":\"materials/m.json\"}" } + "]}"
        val material = "{\"passes\":[{\"shader\":\"fx/heavy\"}],\"pad\":\"" + "x".repeat(100_000) + "\"}"
        val refs = (1..1000).joinToString(",") { "{\"file\":\"effects/e.json\"}" }
        val scene = "{\"general\":{},\"objects\":[{\"fullscreen\":true,\"effects\":[$refs]},{\"fullscreen\":true,\"effects\":[$refs]}]}"
        val reads = HashMap<String, Int>()
        val out = HeavyShader.fullScreenFragments(scene) { name ->
            reads[name] = (reads[name] ?: 0) + 1
            if (name.startsWith("effects/")) effect else material
        }
        assertEquals(setOf("shaders/fx/heavy.frag"), out)
        assertEquals(mapOf("effects/e.json" to 1, "materials/m.json" to 1), reads)
    }

    @Test
    fun fullScreenFragmentsIsBoundedAndCancellable() {
        // Every pass names a different material: the reads stop at the caps.
        val effect = "{\"passes\":[" + (1..20_000).joinToString(",") { "{\"material\":\"materials/m$it.json\"}" } + "]}"
        val scene = "{\"general\":{},\"objects\":[{\"fullscreen\":true,\"effects\":[{\"file\":\"effects/e.json\"}]}]}"
        var reads = 0
        HeavyShader.fullScreenFragments(scene) { name ->
            reads++
            if (name.startsWith("effects/")) effect else "{\"passes\":[{\"shader\":\"fx/a\"}]}"
        }
        assertTrue("$reads reads", reads <= HeavyShader.MAX_FILES)
        // Many distinct effect names, each a large file: the character budget stops the parsing.
        val big = "{\"passes\":[],\"pad\":\"" + "x".repeat(1_000_000) + "\"}"
        val many = (1..100).joinToString(",") { "{\"file\":\"effects/e$it.json\"}" }
        var parsedChars = 0L
        HeavyShader.fullScreenFragments("{\"general\":{},\"objects\":[{\"fullscreen\":true,\"effects\":[$many]}]}") {
            parsedChars += big.length
            big
        }
        assertTrue("$parsedChars characters read", parsedChars <= HeavyShader.MAX_PARSED_CHARS + big.length)
        // Cancel is honoured inside the loop.
        var calls = 0
        try {
            HeavyShader.fullScreenFragments(scene, { if (++calls > 50) throw ConvertCancelledException() }) { name ->
                if (name.startsWith("effects/")) effect else "{\"passes\":[{\"shader\":\"fx/a\"}]}"
            }
            fail("not cancelled")
        } catch (e: ConvertCancelledException) {
            // expected
        }
    }

    // Review 2C-L3: the fract-redefinition search is linear and calls check per candidate.
    @Test
    fun builtinRedefinitionSearchIsLinearAndCancellable() {
        val lines = "a fract(\n".repeat(28_000) // about 250 KB, every line a candidate
        for (src in listOf(lines, lines + ")\n", lines + ") x\n")) {
            var calls = 0
            val t = ms { assertEquals(0, BuiltinRedefinitionRule.apply(src, ShaderStage.FRAGMENT) { calls++ }.second) }
            assertTrue("took $t ms", t < 5000)
            assertTrue("$calls checks", calls <= 28_000)
        }
        // The whole patcher on the same file (within its size and line limits).
        val t = ms { ShaderPatcher.patch(lines.toByteArray(), stage = ShaderStage.FRAGMENT) }
        assertTrue("took $t ms", t < 10_000)
        var calls = 0
        try {
            BuiltinRedefinitionRule.apply(lines + ")\n", ShaderStage.FRAGMENT) { if (++calls > 100) throw ConvertCancelledException() }
            fail("not cancelled")
        } catch (e: ConvertCancelledException) {
            // expected
        }
        // A real redefinition is still found and removed.
        val real = "float k(float x) { return x; }\nfloat fract(float x)\n{\n\treturn x - floor(x);\n}\nvoid main() {}\n"
        assertEquals(1, BuiltinRedefinitionRule.apply(real, ShaderStage.FRAGMENT) {}.second)
    }
}
