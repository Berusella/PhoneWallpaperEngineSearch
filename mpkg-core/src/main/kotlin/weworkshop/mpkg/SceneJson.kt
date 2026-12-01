package weworkshop.mpkg

/** The one edit made to scene.json for a reduced package. */
object SceneJson {
    private val GENERAL = Regex("\\n\\t\"general\"\\s*:\\s*\\{") // a depth-1 key (WE pretty-prints with tabs)

    /**
     * Adds `"texturereduction" : N` as the first key of the top-level "general" object (WallHub2.0
     * StreamingSceneJson.rewriteTextureReduction, MIT; repkg-Re records the divisor under this
     * name too). A text insert in Wallpaper Engine's own tab/CRLF style; everything else stays
     * byte for byte. Throws [IllegalStateException] when the key is already there or there is no
     * top-level "general" object.
     */
    fun addTextureReduction(scene: ByteArray, r: Int): ByteArray {
        val s = String(scene, Charsets.UTF_8)
        check(!s.contains("\"texturereduction\"")) { "scene.json already has texturereduction" }
        val g = GENERAL.find(s) ?: throw IllegalStateException("no top-level general object in scene.json")
        val at = g.range.last + 1
        val nl = if (s.contains("\r\n")) "\r\n" else "\n"
        var next = at
        while (next < s.length && s[next].isWhitespace()) next++
        // An empty "general" takes the key without a comma (a trailing comma isn't JSON).
        val ins = "$nl\t\t\"texturereduction\" : $r" + if (next < s.length && s[next] == '}') "" else ","
        return (s.substring(0, at) + ins + s.substring(at)).toByteArray(Charsets.UTF_8)
    }
}
