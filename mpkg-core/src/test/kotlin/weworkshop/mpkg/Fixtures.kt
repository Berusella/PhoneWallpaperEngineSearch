package weworkshop.mpkg

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/**
 * Tiny synthetic Wallpaper Engine files built in memory: packages, textures, PNG and JPEG images,
 * shaders and a scene.json. No Workshop content is used anywhere in these tests.
 */
object Fixtures {
    fun le(v: Int) = Le.bytes(v)

    /** A package with [version] ("PKGV0023") and the entries in the given order. */
    fun pkg(version: String, entries: List<Pair<String, ByteArray>>): ByteArray {
        val o = ByteArrayOutputStream()
        val vb = version.toByteArray(Charsets.US_ASCII)
        o.write(le(vb.size)); o.write(vb)
        o.write(le(entries.size))
        var off = 0
        for ((name, data) in entries) {
            val nb = name.toByteArray(Charsets.UTF_8)
            o.write(le(nb.size)); o.write(nb)
            o.write(le(off)); o.write(le(data.size))
            off += data.size
        }
        for ((_, data) in entries) o.write(data)
        return o.toByteArray()
    }

    class Mip(val w: Int, val h: Int, val data: ByteArray, val lz4: Boolean = false, val decompressed: Int = data.size)

    /** A TEX file; [imageFormat] and [videoMp4] are written only where the container has them. */
    fun tex(
        container: String = "TEXB0004",
        format: Int = 0,
        flags: Int = 2,
        texW: Int,
        texH: Int,
        imgW: Int = texW,
        imgH: Int = texH,
        unk: Int = 0,
        imageFormat: Int = -1,
        videoMp4: Int = 0,
        images: List<List<Mip>>,
        tail: ByteArray = ByteArray(0),
        v4Condition: Boolean = false,
    ): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(Le.cstr("TEXV0005")); o.write(Le.cstr("TEXI0001"))
        for (v in intArrayOf(format, flags, texW, texH, imgW, imgH, unk)) o.write(le(v))
        o.write(Le.cstr(container))
        o.write(le(images.size))
        if (container == "TEXB0003") o.write(le(imageFormat))
        if (container == "TEXB0004") { o.write(le(imageFormat)); o.write(le(videoMp4)) }
        for (mips in images) {
            o.write(le(mips.size))
            for (m in mips) {
                if (v4Condition) { o.write(le(1)); o.write(le(2)); o.write(Le.cstr("{}")); o.write(le(1)) }
                o.write(le(m.w)); o.write(le(m.h))
                if (container != "TEXB0001") { o.write(le(if (m.lz4) 1 else 0)); o.write(le(m.decompressed)) }
                o.write(le(m.data.size)); o.write(m.data)
            }
        }
        o.write(tail)
        return o.toByteArray()
    }

    /** A PNG with straight-alpha ARGB pixels from [argb]. */
    fun png(w: Int, h: Int, argb: (Int, Int) -> Int): ByteArray {
        val bi = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) bi.setRGB(x, y, argb(x, y))
        return ByteArrayOutputStream().also { ImageIO.write(bi, "png", it) }.toByteArray()
    }

    fun jpeg(w: Int, h: Int, rgb: (Int, Int) -> Int): ByteArray {
        val bi = BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR)
        for (y in 0 until h) for (x in 0 until w) bi.setRGB(x, y, rgb(x, y))
        return ByteArrayOutputStream().also { ImageIO.write(bi, "jpg", it) }.toByteArray()
    }

    /** The pixel pattern the PNG tests check: colour from x and y, a transparent and a half-transparent column. */
    fun pattern(x: Int, y: Int): Int {
        val a = when (x % 4) { 0 -> 0xFF; 1 -> 0x80; 2 -> 0x00; else -> 0xFF }
        val r = (x * 37) and 0xff
        val g = (y * 53) and 0xff
        val b = ((x + y) * 11) and 0xff
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    const val SHADER_FRAG = "uniform float feather;\nvarying vec3 v_TexCoord;\nvoid main() {\n\tfloat a = smoothstep(feather, 0, v_TexCoord.x);\n\tgl_FragColor = vec4(a, a, a, 1.0);\n}\n"
    const val SHADER_PLAIN = "void main() {\n\tgl_Position = vec4(0.0);\n}\n"
    const val SCENE_JSON = "{\r\n\t\"camera\" : {},\r\n\t\"general\" : \r\n\t{\r\n\t\t\"ambientcolor\" : \"0.3 0.3 0.3\"\r\n\t},\r\n\t\"objects\" : []\r\n}"

    /**
     * A scene folder: scene.pkg with a PNG colour texture (materials/, reducible), a JPEG one, a PNG
     * in a sub-folder, a raw RG88 mask, a DXT5 texture, an mp3, a shader that needs the patch, one
     * that doesn't, scene.json; project.json and preview.jpg beside it.
     */
    fun sceneDir(root: File, extraTex: List<Pair<String, ByteArray>> = emptyList(), withScene: Boolean = true): File {
        val dir = File(root, "3900000999").apply { mkdirs() }
        val png = png(10, 6, ::pattern)
        val jpg = jpeg(16, 8) { x, y -> ((x * 15) shl 16) or ((y * 30) shl 8) or 0x40 }
        val entries = mutableListOf<Pair<String, ByteArray>>()
        if (withScene) entries += "scene.json" to SCENE_JSON.toByteArray()
        entries += "materials/Colour.tex" to tex(texW = 16, texH = 8, imgW = 10, imgH = 6, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Mip(10, 6, png), Mip(5, 3, png))))
        entries += "materials/photo.tex" to tex(container = "TEXB0003", texW = 16, texH = 8, imageFormat = Tex.IMAGE_JPEG, images = listOf(listOf(Mip(16, 8, jpg))))
        entries += "materials/sub/inner.tex" to tex(texW = 10, texH = 6, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Mip(10, 6, png))))
        val mask = ByteArray(8 * 4 * 2) { (it % 7).toByte() }
        val maskLz = Lz4.compress(mask).let { it.bytes.copyOf(it.length) }
        entries += "materials/masks/mask.tex" to tex(format = 8, texW = 8, texH = 4, images = listOf(listOf(Mip(8, 4, maskLz, lz4 = true, decompressed = mask.size))))
        entries += "materials/dxt.tex" to tex(format = Tex.FORMAT_DXT5, texW = 8, texH = 8, images = listOf(listOf(Mip(8, 8, ByteArray(64) { 3 }))))
        entries += "sounds/track.mp3" to ByteArray(300) { 1 }
        entries += "shaders/effects/fx.frag" to SHADER_FRAG.toByteArray()
        entries += "shaders/effects/fx.vert" to SHADER_PLAIN.toByteArray()
        entries += extraTex
        File(dir, "scene.pkg").writeBytes(pkg("PKGV0023", entries))
        File(dir, "project.json").writeText("{\n\t\"file\" : \"scene.json\",\n\t\"preview\" : \"preview.jpg\",\n\t\"title\" : \"Synthetic\",\n\t\"type\" : \"scene\"\n}")
        File(dir, "preview.jpg").writeBytes(jpeg(4, 4) { _, _ -> 0x336699 })
        return dir
    }

    /** Reads an .mpkg back: (version, name -> bytes, names in file order). */
    fun readMpkg(f: File): Triple<String, Map<String, ByteArray>, List<String>> {
        java.io.RandomAccessFile(f, "r").use { raf ->
            val p = PkgFormat.read(raf)
            val map = LinkedHashMap<String, ByteArray>()
            for (e in p.entries) map[e.name] = PkgFormat.readEntry(raf, p, e)
            return Triple(p.version, map, p.entries.map { it.name })
        }
    }

    /** The RGBA bytes of a materialized texture's first image (LZ4 undone). */
    fun rgbaOf(texBytes: ByteArray): Triple<TexInfo, Size, ByteArray> {
        val t = Tex.parse(texBytes)
        val m = t.images[0][0]
        val raw = if (m.lz4 == 1) Lz4.decompress(texBytes, m.dataOff, m.dataLen, m.decompressed) else texBytes.copyOfRange(m.dataOff, m.dataOff + m.dataLen)
        return Triple(t, Size(m.w, m.h), raw)
    }
}
