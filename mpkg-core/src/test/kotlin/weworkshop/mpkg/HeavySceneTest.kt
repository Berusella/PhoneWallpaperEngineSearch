package weworkshop.mpkg

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which fragment shaders run on a full-screen layer (HeavyShader.fullScreenFragments), from synthetic JSON. */
class HeavySceneTest {
    private val files = mapOf(
        "effects/a/effect.json" to "{\"passes\":[{\"material\":\"materials/a.json\"}]}",
        "materials/a.json" to "{\"passes\":[{\"shader\":\"fx/a\"}]}",
        // a two-pass effect: the first pass renders into a half-size buffer
        "effects/b/effect.json" to "{\"passes\":[{\"material\":\"materials/b1.json\",\"target\":\"_rt_half\"},{\"material\":\"materials/b2.json\"}]," +
            "\"fbos\":[{\"name\":\"_rt_half\",\"scale\":2}]}",
        "materials/b1.json" to "{\"passes\":[{\"shader\":\"fx/b1\"}]}",
        "materials/b2.json" to "{\"passes\":[{\"shader\":\"fx/b2\"}]}",
    )

    private fun scene(vararg objects: String) =
        "{\"general\":{\"orthogonalprojection\":{\"height\":2160,\"width\":3840}},\"objects\":[${objects.joinToString(",")}]}"

    private fun run(s: String) = HeavyShader.fullScreenFragments(s) { files[it] }

    @Test
    fun compositionLayer() {
        val o = "{\"image\":\"models/util/projectlayer.json\",\"size\":\"10 10\",\"effects\":[{\"file\":\"effects/a/effect.json\"}]}"
        assertEquals(setOf("shaders/fx/a.frag"), run(scene(o)))
    }

    @Test
    fun bySize() {
        val big = "{\"image\":\"models/x.json\",\"size\":\"3500.0 2000.0\",\"effects\":[{\"file\":\"effects/a/effect.json\"}]}"
        val small = "{\"image\":\"models/x.json\",\"size\":\"1000.0 2000.0\",\"effects\":[{\"file\":\"effects/a/effect.json\"}]}"
        assertEquals(setOf("shaders/fx/a.frag"), run(scene(big)))
        assertEquals(emptySet<String>(), run(scene(small)))
        assertEquals(setOf("shaders/fx/a.frag"), run(scene("{\"fullscreen\":true,\"effects\":[{\"file\":\"effects/a/effect.json\"}]}")))
    }

    @Test
    fun reducedPassesAndMissingFilesDontCount() {
        val o = "{\"image\":\"models/util/fullscreenlayer.json\",\"effects\":[{\"file\":\"effects/b/effect.json\"},{\"file\":\"effects/builtin/effect.json\"}]}"
        assertEquals(setOf("shaders/fx/b2.frag"), run(scene(o)))
        assertEquals(emptySet<String>(), run("not json"))
    }
}
