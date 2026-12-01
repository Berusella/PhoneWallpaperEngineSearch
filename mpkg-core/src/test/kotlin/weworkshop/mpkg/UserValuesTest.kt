package weworkshop.mpkg

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * User-property values copied from project.json into scene.json. SCENE_OUT is what the
 * experiment's postprocess.py bake (whose file worked on the phone) wrote for SCENE_IN and
 * PROJECT; colours, a bool, a slider, tiny and huge numbers, a combo and a text.
 */
class UserValuesTest {
    private fun bake(scene: String, project: String = PROJECT) = UserValues.bake(scene.toByteArray(), project.toByteArray())

    private val SCENE_IN = "{\n" +
        "\t\"general\" : \n" +
        "\t{\n" +
        "\t\t\"clearcolor\" : \"0.70000 0.70000 0.70000\"\n" +
        "\t},\n" +
        "\t\"objects\" : \n" +
        "\t[\n" +
        "\t\t{\n" +
        "\t\t\t\"color\" : \n" +
        "\t\t\t{\n" +
        "\t\t\t\t\"user\" : \"tint\",\n" +
        "\t\t\t\t\"value\" : \"1.00000 0.00000 0.00000\"\n" +
        "\t\t\t},\n" +
        "\t\t\t\"visible\" : \n" +
        "\t\t\t{\n" +
        "\t\t\t\t\"user\" : \"showstars\",\n" +
        "\t\t\t\t\"value\" : true\n" +
        "\t\t\t},\n" +
        "\t\t\t\"alpha\" : \n" +
        "\t\t\t{\n" +
        "\t\t\t\t\"user\" : \"opacity\",\n" +
        "\t\t\t\t\"value\" : 0.64999998\n" +
        "\t\t\t},\n" +
        "\t\t\t\"speed\" : { \"user\" : \"speed\", \"value\" : 2.0 },\n" +
        "\t\t\t\"small\" : { \"user\" : \"tiny\", \"value\" : 1 },\n" +
        "\t\t\t\"big\" : { \"user\" : \"huge\", \"value\" : 1 },\n" +
        "\t\t\t\"text\" : { \"user\" : \"caption\", \"value\" : \"Hello\" },\n" +
        "\t\t\t\"mode\" : { \"user\" : \"mode\", \"value\" : 1 },\n" +
        "\t\t\t\"unknown\" : { \"user\" : \"notinproject\", \"value\" : 5 }\n" +
        "\t\t}\n" +
        "\t]\n" +
        "}"

    private val SCENE_OUT = "{\n" +
        "\t\"general\" : \n" +
        "\t{\n" +
        "\t\t\"clearcolor\" : \"0.70000 0.70000 0.70000\"\n" +
        "\t},\n" +
        "\t\"objects\" : \n" +
        "\t[\n" +
        "\t\t{\n" +
        "\t\t\t\"color\" : \n" +
        "\t\t\t{\n" +
        "\t\t\t\t\"user\" : \"tint\",\n" +
        "\t\t\t\t\"value\" : \"0.00000 1.00000 0.86667\"\n" +
        "\t\t\t},\n" +
        "\t\t\t\"visible\" : \n" +
        "\t\t\t{\n" +
        "\t\t\t\t\"user\" : \"showstars\",\n" +
        "\t\t\t\t\"value\" : false\n" +
        "\t\t\t},\n" +
        "\t\t\t\"alpha\" : \n" +
        "\t\t\t{\n" +
        "\t\t\t\t\"user\" : \"opacity\",\n" +
        "\t\t\t\t\"value\" : 0.3\n" +
        "\t\t\t},\n" +
        "\t\t\t\"speed\" : { \"user\" : \"speed\", \"value\" : 2.0 },\n" +
        "\t\t\t\"small\" : { \"user\" : \"tiny\", \"value\" : 1e-05 },\n" +
        "\t\t\t\"big\" : { \"user\" : \"huge\", \"value\" : 1e+16 },\n" +
        "\t\t\t\"text\" : { \"user\" : \"caption\", \"value\" : \"Gr\\u00fc\\u00dfe \\\"x\\\"\" },\n" +
        "\t\t\t\"mode\" : { \"user\" : \"mode\", \"value\" : 2 },\n" +
        "\t\t\t\"unknown\" : { \"user\" : \"notinproject\", \"value\" : 5 }\n" +
        "\t\t}\n" +
        "\t]\n" +
        "}"

    private val PROJECT = "{\n" +
        "\t\"general\" : {\n" +
        "\t\t\"properties\" : {\n" +
        "\t\t\t\"tint\" : { \"type\" : \"color\", \"value\" : \"0 1 0.8666666666666667\" },\n" +
        "\t\t\t\"showstars\" : { \"type\" : \"bool\", \"value\" : false },\n" +
        "\t\t\t\"opacity\" : { \"type\" : \"slider\", \"value\" : 0.3 },\n" +
        "\t\t\t\"speed\" : { \"type\" : \"slider\", \"value\" : 2 },\n" +
        "\t\t\t\"tiny\" : { \"type\" : \"slider\", \"value\" : 1e-05 },\n" +
        "\t\t\t\"huge\" : { \"type\" : \"slider\", \"value\" : 1e+16 },\n" +
        "\t\t\t\"caption\" : { \"type\" : \"textinput\", \"value\" : \"Gr\u00fc\u00dfe \\\"x\\\"\" },\n" +
        "\t\t\t\"mode\" : { \"type\" : \"combo\", \"value\" : 2 },\n" +
        "\t\t\t\"info\" : { \"type\" : \"text\" }\n" +
        "\t\t}\n" +
        "\t},\n" +
        "\t\"title\" : \"Synthetic\"\n" +
        "}"

    @Test
    fun matchesTheExperiment() {
        val r = bake(SCENE_IN)
        assertEquals(SCENE_OUT, String(r.bytes, Charsets.UTF_8))
        assertEquals(7, r.changes.size)
        assertTrue(r.changes.toString(), r.changes.contains("user \"tint\" \"1.00000 0.00000 0.00000\" -> \"0.00000 1.00000 0.86667\""))
    }

    @Test
    fun equalNumbersAndUnknownNamesStay() {
        // speed: 2 in project.json, 2.0 in scene.json; notinproject: no such property
        val out = String(bake(SCENE_IN).bytes, Charsets.UTF_8)
        assertTrue(out.contains("{ \"user\" : \"speed\", \"value\" : 2.0 }"))
        assertTrue(out.contains("{ \"user\" : \"notinproject\", \"value\" : 5 }"))
    }

    @Test
    fun nothingToDoKeepsTheBytes() {
        val same = SCENE_OUT.toByteArray()
        val r = UserValues.bake(same, PROJECT.toByteArray())
        assertSame(same, r.bytes)
        assertEquals(0, r.changes.size)
        val noProps = UserValues.bake(SCENE_IN.toByteArray(), "{\"title\":\"x\"}".toByteArray())
        assertEquals(SCENE_IN, String(noProps.bytes, Charsets.UTF_8))
        assertEquals(SCENE_IN, String(UserValues.bake(SCENE_IN.toByteArray(), "not json".toByteArray()).bytes, Charsets.UTF_8))
        assertEquals("not json {", String(UserValues.bake("not json {".toByteArray(), PROJECT.toByteArray()).bytes, Charsets.UTF_8))
    }

    @Test
    fun crlfAndProjectBomAreFine() {
        val crlf = SCENE_IN.replace("\n", "\r\n")
        val r = UserValues.bake(crlf.toByteArray(), ("\uFEFF" + PROJECT).toByteArray())
        assertEquals(SCENE_OUT.replace("\n", "\r\n"), String(r.bytes, Charsets.UTF_8))
    }

    @Test
    fun conditionBindings() {
        val scene = "{\"objects\":[{\"visible\":{\"user\":{\"condition\":\"2\",\"name\":\"mode\"},\"value\":false}}," +
            "{\"visible\":{\"user\":{\"condition\":\"1\",\"name\":\"mode\"},\"value\":true}}]}"
        val out = String(bake(scene).bytes, Charsets.UTF_8)
        assertEquals(
            "{\"objects\":[{\"visible\":{\"user\":{\"condition\":\"2\",\"name\":\"mode\"},\"value\":true}}," +
                "{\"visible\":{\"user\":{\"condition\":\"1\",\"name\":\"mode\"},\"value\":false}}]}",
            out,
        )
    }

    @Test
    fun valueBeforeUserAndMismatchedTypes() {
        // the key order doesn't matter; a string where the scene has a number is left alone;
        // a one-number string is not turned into the colour form
        val project = "{\"general\":{\"properties\":{\"a\":{\"value\":0.5},\"b\":{\"value\":\"3\"},\"c\":{\"value\":\"4\"}}}}"
        val scene = "{\"x\":{\"value\":1,\"user\":\"a\"},\"y\":{\"user\":\"b\",\"value\":2},\"z\":{\"user\":\"c\",\"value\":\"1\"}}"
        assertEquals("{\"x\":{\"value\":0.5,\"user\":\"a\"},\"y\":{\"user\":\"b\",\"value\":2},\"z\":{\"user\":\"c\",\"value\":\"4\"}}", String(bake(scene, project).bytes, Charsets.UTF_8))
    }

    @Test
    fun boolFromOtherTypes() {
        val project = "{\"general\":{\"properties\":{\"on\":{\"value\":0},\"text\":{\"value\":\"\"}}}}"
        val scene = "{\"a\":{\"user\":\"on\",\"value\":true},\"b\":{\"user\":\"text\",\"value\":true}}"
        assertEquals("{\"a\":{\"user\":\"on\",\"value\":false},\"b\":{\"user\":\"text\",\"value\":false}}", String(bake(scene, project).bytes, Charsets.UTF_8))
    }

    // C-L5: only values of the kind scene.json holds, never a token that isn't JSON.
    @Test
    fun textIsNotTurnedIntoAColour() {
        val project = "{\"general\":{\"properties\":{\"t\":{\"value\":\"2025\"},\"u\":{\"value\":\"12 30\"},\"c\":{\"value\":\"0 1 0.5\"},\"d\":{\"value\":\"0 1\"}}}}"
        val scene = "{\"a\":{\"user\":\"t\",\"value\":\"Hello World\"},\"b\":{\"user\":\"u\",\"value\":\"New York City\"}," +
            "\"c\":{\"user\":\"c\",\"value\":\"1 0 0\"},\"d\":{\"user\":\"d\",\"value\":\"1 0 0\"}}"
        assertEquals(
            "{\"a\":{\"user\":\"t\",\"value\":\"2025\"},\"b\":{\"user\":\"u\",\"value\":\"12 30\"}," +
                "\"c\":{\"user\":\"c\",\"value\":\"0.00000 1.00000 0.50000\"},\"d\":{\"user\":\"d\",\"value\":\"0 1\"}}",
            String(bake(scene, project).bytes, Charsets.UTF_8),
        )
    }

    @Test
    fun aBooleanIsNotWrittenIntoANumber() {
        val project = "{\"general\":{\"properties\":{\"on\":{\"value\":false}}}}"
        val scene = "{\"alpha\":{\"user\":\"on\",\"value\":0.5}}"
        val r = bake(scene, project)
        assertEquals(scene, String(r.bytes, Charsets.UTF_8))
        assertEquals(0, r.changes.size)
    }

    @Test
    fun infinityIsNeverWritten() {
        val project = "{\"general\":{\"properties\":{\"x\":{\"value\":1e999}}}}"
        val scene = "{\"s\":{\"user\":\"x\",\"value\":0.5}}"
        assertEquals(scene, String(bake(scene, project).bytes, Charsets.UTF_8))
    }

    // C-L4: a failure while baking leaves the scene as it was, with a reason.
    @Test
    fun hugeConditionNumbersDontThrow() {
        for (cond in listOf("1e999999999", "1e2147483648", "-1e-999999999")) {
            val project = "{\"general\":{\"properties\":{\"mode\":{\"value\":$cond}}}}"
            val scene = "{\"v\":{\"user\":{\"condition\":\"1\",\"name\":\"mode\"},\"value\":true}," +
                "\"w\":{\"user\":{\"condition\":$cond,\"name\":\"mode\"},\"value\":false}}"
            val r = bake(scene, project) // must return, not throw
            assertTrue(String(r.bytes, Charsets.UTF_8).startsWith("{\"v\""))
        }
    }

    @Test
    fun aProblemWhileBakingKeepsTheScene() {
        // A number BigDecimal can't read (an exponent past Int) inside a condition.
        val project = "{\"general\":{\"properties\":{\"mode\":{\"value\":1e9999999999}}}}"
        val scene = "{\"v\":{\"user\":{\"condition\":\"1\",\"name\":\"mode\"},\"value\":true}}".toByteArray()
        val r = UserValues.bake(scene, project.toByteArray())
        assertSame(scene, r.bytes)
        assertEquals(0, r.changes.size)
        assertTrue(r.problem != null)
    }

    @Test
    fun pythonNumberForms() {
        val r = UserValues.Py.Companion
        assertEquals("0.3", r.repr(0.3))
        assertEquals("0.2", r.repr(0.2))
        assertEquals("1e-05", r.repr(0.00001))
        assertEquals("0.0001", r.repr(0.0001))
        assertEquals("1.5e-07", r.repr(1.5e-7))
        assertEquals("1e+16", r.repr(1e16))
        assertEquals("1000000000000000.0", r.repr(1e15))
        assertEquals("100.0", r.repr(100.0))
        assertEquals("-2.5", r.repr(-2.5))
        assertEquals("0.64999998", r.repr(0.64999998))
        assertEquals("0.1", r.repr(0.1))
        assertEquals("-0.0", r.repr(-0.0))
        assertEquals("0.00000 1.00000 0.86667", UserValues.colour("0 1 0.8666666666666667"))
        assertEquals("0.01562 -0.00000", UserValues.colour("0.015625 -0.000001"))
        assertEquals(null, UserValues.colour("red"))
        assertEquals("\"a\\\"b\\u00e9\\n\"", r.quote("a\"bé\n"))
    }

    @Test
    fun onlyValueTokensChange() {
        val inB = SCENE_IN.toByteArray()
        val outB = bake(SCENE_IN).bytes
        // everything up to the first changed value is identical
        val first = SCENE_IN.indexOf("1.00000 0.00000 0.00000")
        assertArrayEquals(inB.copyOf(first), outB.copyOf(first))
    }
}
