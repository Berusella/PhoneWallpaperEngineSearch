package weworkshop.mpkg

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SceneConverterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val decoder = ImageIoDecoder()

    private fun convert(dir: File, divisor: Int, lz4: Boolean = true, listener: ConvertListener = object : ConvertListener {}): ConvertResult {
        val out = File(tmp.root, "out/${dir.name}.mpkg")
        return SceneConverter.convert(dir, out, File(tmp.root, "work"), ConvertOptions(divisor = divisor, lz4 = lz4, decodedOnHeap = true), decoder, listener)
    }

    /** Converter.java's resizeArea, verbatim in Kotlin: the streaming version must give the same bytes. */
    private fun referenceResize(src: ByteArray, sw: Int, sh: Int, dw: Int, dh: Int): ByteArray {
        val d = ByteArray(dw * dh * 4)
        for (y in 0 until dh) {
            val top = (y.toLong() * sh / dh).toInt()
            val bottom = maxOf(top + 1, ((y + 1).toLong() * sh / dh).toInt())
            for (x in 0 until dw) {
                val left = (x.toLong() * sw / dw).toInt()
                val right = maxOf(left + 1, ((x + 1).toLong() * sw / dw).toInt())
                var r = 0L; var g = 0L; var b = 0L; var a = 0L; var rs = 0L; var gs = 0L; var bs = 0L
                val count = (right - left) * (bottom - top)
                for (sy in top until bottom) {
                    var si = (sy * sw + left) * 4
                    for (sx in left until right) {
                        val pa = src[si + 3].toInt() and 0xff
                        val pr = src[si].toInt() and 0xff; val pg = src[si + 1].toInt() and 0xff; val pb = src[si + 2].toInt() and 0xff
                        r += pr.toLong() * pa; g += pg.toLong() * pa; b += pb.toLong() * pa; a += pa
                        rs += pr; gs += pg; bs += pb
                        si += 4
                    }
                }
                val o = (y * dw + x) * 4
                if (a > 0) {
                    d[o] = ((r + a / 2) / a).toInt().toByte(); d[o + 1] = ((g + a / 2) / a).toInt().toByte(); d[o + 2] = ((b + a / 2) / a).toInt().toByte()
                } else {
                    d[o] = ((rs + count / 2) / count).toInt().toByte(); d[o + 1] = ((gs + count / 2) / count).toInt().toByte(); d[o + 2] = ((bs + count / 2) / count).toInt().toByte()
                }
                d[o + 3] = ((a + count / 2) / count).toInt().toByte()
            }
        }
        return d
    }

    private fun patternRgba(w: Int, h: Int): ByteArray {
        val px = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val c = Fixtures.pattern(x, y)
            val o = (y * w + x) * 4
            px[o] = (c ushr 16).toByte(); px[o + 1] = (c ushr 8).toByte(); px[o + 2] = c.toByte(); px[o + 3] = (c ushr 24).toByte()
        }
        return px
    }

    @Test
    fun originalSize() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        val pkgBefore = File(dir, "scene.pkg").readBytes()
        val r = convert(dir, 1)
        val (ver, data, order) = Fixtures.readMpkg(r.out)
        assertEquals("PKGM0020", ver)
        assertEquals(order.sortedWith(compareBy<String> { it.lowercase() }.thenBy { it }), order)
        assertFalse("audio dropped", data.keys.any { it.endsWith(".mp3") })
        assertTrue(data.containsKey("project.json"))
        assertArrayEquals(File(dir, "preview.jpg").readBytes(), data["preview.jpg"])
        assertArrayEquals(Fixtures.SCENE_JSON.toByteArray(), data["scene.json"])
        assertArrayEquals("the source folder is never changed", pkgBefore, File(dir, "scene.pkg").readBytes())

        // PNG: exact straight-alpha RGBA, rows top to bottom, header = decoded size.
        val (t, size, rgba) = Fixtures.rgbaOf(data["materials/Colour.tex"]!!)
        assertEquals(Size(10, 6), size)
        assertEquals(0, t.format); assertEquals("TEXB0004", t.container); assertEquals(-1, t.imageFormat)
        assertEquals(10, t.texW); assertEquals(6, t.texH); assertEquals(10, t.imgW); assertEquals(6, t.imgH)
        assertEquals(2, t.flags)
        assertEquals(1, t.images[0].size)
        assertArrayEquals(patternRgba(10, 6), rgba)
        // a half-transparent pixel keeps its colour (no premultiplication): x = 1, y = 2
        val o = (2 * 10 + 1) * 4
        assertEquals(0x80, rgba[o + 3].toInt() and 0xff)
        assertEquals(37, rgba[o].toInt() and 0xff)
        assertEquals(106, rgba[o + 1].toInt() and 0xff)

        // JPEG from TEXB0003: materialized at its size, opaque.
        val (tj, sj, pj) = Fixtures.rgbaOf(data["materials/photo.tex"]!!)
        assertEquals(Size(16, 8), sj); assertEquals(16, tj.texW)
        assertTrue((0 until 16 * 8).all { pj[it * 4 + 3] == (-1).toByte() })

        // copied unchanged: mask, plain shader
        val src = PkgFormat.read(File(dir, "scene.pkg"))
        java.io.RandomAccessFile(File(dir, "scene.pkg"), "r").use { raf ->
            for (n in listOf("materials/masks/mask.tex", "shaders/effects/fx.vert")) {
                assertArrayEquals(n, PkgFormat.readEntry(raf, src, src.entries.first { it.name == n }), data[n])
            }
        }
        // DXT5: decoded to RGBA8 (every block of the fixture is bytes 3: colour 0x0303 / 0x0303, alpha 3)
        val (tx, sx, px) = Fixtures.rgbaOf(data["materials/dxt.tex"]!!)
        assertEquals(Size(8, 8), sx); assertEquals(0, tx.format); assertEquals(-1, tx.imageFormat)
        assertArrayEquals(Dxt.decode(ByteArray(64) { 3 }, 8, 8, Tex.FORMAT_DXT5).px, px)
        assertTrue(String(data["shaders/effects/fx.frag"]!!).contains("smoothstep(feather, 0.0, v_TexCoord.x)"))
        assertEquals(
            listOf(
                "Sound removed; Wallpaper Engine on Android is silent.",
                "1 compressed (DXT) texture converted to plain pictures; the phone's graphics can't read DXT.",
                "Adjusted 1 shader for the phone's graphics.",
            ),
            r.notes,
        )
        assertEquals(Size(16, 8), r.largest)
        assertFalse(File(tmp.root, "work").exists())
        assertFalse(MpkgWriter.partFile(r.out).exists())
    }

    @Test
    fun halfSize() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        val r = convert(dir, 2)
        val data = Fixtures.readMpkg(r.out).second
        val (t, size, rgba) = Fixtures.rgbaOf(data["materials/Colour.tex"]!!)
        // header keeps the original size; the mip has the reduced one (10 / 2 = 5 -> 8, 6 / 2 = 3 -> 4)
        assertEquals(10, t.texW); assertEquals(6, t.texH); assertEquals(10, t.imgW); assertEquals(6, t.imgH)
        assertEquals(Size(8, 4), size)
        assertArrayEquals(referenceResize(patternRgba(10, 6), 10, 6, 8, 4), rgba)
        // not reducible (sub-folder): full size
        assertEquals(Size(10, 6), Fixtures.rgbaOf(data["materials/sub/inner.tex"]!!).second)
        val json = String(data["scene.json"]!!)
        assertTrue(json.contains("\"texturereduction\" : 2,"))
        assertEquals(Size(8, 4), r.largest)
        // DXT is reduced like the PNGs: 8 x 8 -> 4 x 4, header keeps 8 x 8
        val (tx, sx, _) = Fixtures.rgbaOf(data["materials/dxt.tex"]!!)
        assertEquals(Size(4, 4), sx); assertEquals(8, tx.texW)
        assertFalse(r.notes.toString(), r.notes.any { it.contains("kept at full size because") })
        assertTrue(r.notes.contains("1 texture outside the main materials folder kept at full size."))
    }

    @Test
    fun areaFilterWeighsByAlpha() {
        // one opaque red pixel next to a transparent green one: the average is red, half transparent
        val src = Rgba(2, 1, byteArrayOf(-1, 0, 0, -1, 0, -1, 0, 0))
        val out = Pixels.resizeArea(src, 1, 1)
        assertArrayEquals(byteArrayOf(-1, 0, 0, 128.toByte()), out.px)
        // fully transparent: the plain average colour
        val clear = Rgba(2, 1, byteArrayOf(100, 0, 0, 0, 50, 0, 0, 0))
        assertArrayEquals(byteArrayOf(75, 0, 0, 0), Pixels.resizeArea(clear, 1, 1).px)
        // a larger random image: streaming == reference
        val r = java.util.Random(3)
        val big = ByteArray(37 * 23 * 4).also { r.nextBytes(it) }
        for ((dw, dh) in listOf(20 to 12, 12 to 8, 9 to 23, 37 to 5)) {
            assertArrayEquals(referenceResize(big, 37, 23, dw, dh), Pixels.resizeArea(Rgba(37, 23, big), dw, dh).px)
        }
    }

    @Test
    fun lz4IsUsedOnlyWhenSmaller() {
        val flat = Fixtures.png(64, 64) { _, _ -> 0xFF204060.toInt() }
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/flat.tex" to Fixtures.tex(texW = 64, texH = 64, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(64, 64, flat))))))
        val data = Fixtures.readMpkg(convert(dir, 1).out).second
        val t = Tex.parse(data["materials/flat.tex"]!!)
        assertEquals(1, t.images[0][0].lz4)
        assertEquals(64 * 64 * 4, t.images[0][0].decompressed)
        val raw = Fixtures.readMpkg(convert(dir, 1, lz4 = false).out).second
        assertEquals(0, Tex.parse(raw["materials/flat.tex"]!!).images[0][0].lz4)
    }

    @Test
    fun animatedAndVideoAreCopied() {
        val png = Fixtures.png(8, 8) { _, _ -> -1 }
        val gif = Fixtures.tex(flags = 2 or Tex.FLAG_GIF, texW = 8, texH = 8, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(8, 8, png))), tail = "TEXS0003".toByteArray() + ByteArray(8))
        val video = Fixtures.tex(flags = 2 or Tex.FLAG_VIDEO, texW = 8, texH = 8, imageFormat = Tex.IMAGE_MP4, videoMp4 = 1, v4Condition = true, images = listOf(listOf(Fixtures.Mip(8, 8, ByteArray(30)))))
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/anim.tex" to gif, "materials/clip.tex" to video))
        val r = convert(dir, 2)
        val data = Fixtures.readMpkg(r.out).second
        assertArrayEquals(gif, data["materials/anim.tex"])
        assertArrayEquals(video, data["materials/clip.tex"])
        assertTrue(r.notes.toString(), r.notes.contains("1 animated texture copied unchanged and not reduced; it may not move on the phone."))
        assertTrue(r.notes.contains("1 video texture copied unchanged."))
    }

    @Test
    fun unknownTextureFailsAndWritesNothing() {
        val bad = String(Fixtures.tex(texW = 4, texH = 4, images = listOf(listOf(Fixtures.Mip(4, 4, ByteArray(64))))), Charsets.ISO_8859_1)
            .replace("TEXB0004", "TEXB0009").toByteArray(Charsets.ISO_8859_1)
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/new.tex" to bad))
        val out = File(tmp.root, "out/${dir.name}.mpkg").apply { parentFile.mkdirs(); writeText("old") }
        try {
            convert(dir, 1)
            fail()
        } catch (e: ConvertException) {
            assertTrue(e.message!!, e.message!!.contains("materials/new.tex") && e.message!!.contains("TEXB0009"))
        }
        assertEquals("old", out.readText())
        assertFalse(MpkgWriter.partFile(out).exists())
    }

    @Test
    fun cancelStopsCleanly() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        var textures = 0
        val listener = object : ConvertListener {
            override fun progress(p: ConvertProgress) {
                if (p.step == ConvertProgress.Step.TEXTURE) textures++
            }

            override fun isCancelled() = textures >= 2
        }
        try {
            convert(dir, 2, listener = listener)
            fail()
        } catch (e: ConvertCancelledException) {
            // expected
        }
        val out = File(tmp.root, "out/${dir.name}.mpkg")
        assertFalse(out.exists())
        assertFalse(MpkgWriter.partFile(out).exists())
        assertFalse(File(tmp.root, "work").exists())
    }

    @Test
    fun progressCountsTextures() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        val seen = mutableListOf<String>()
        convert(dir, 1, listener = object : ConvertListener {
            override fun progress(p: ConvertProgress) {
                seen += p.text
            }
        })
        assertEquals(listOf("reading the scene", "texture 1 of 4", "texture 2 of 4", "texture 3 of 4", "texture 4 of 4", "writing the package"), seen)
    }

    @Test
    fun halfNeedsSceneJson() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), withScene = false)
        try {
            convert(dir, 2)
            fail()
        } catch (e: ConvertException) {
            assertTrue(e.message!!.contains("scene.json"))
        }
        assertNotNull(convert(dir, 1))
    }

    @Test
    fun planReportsSizes() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        val p = SceneConverter.plan(dir, decoder)
        assertEquals(Size(16, 8), p.largestColour)
        assertEquals(Size(8, 4), p.largestAfter(2))
        assertEquals(Size(4, 4), p.largestAfter(4))
        assertEquals(4, p.toMaterialize)
        assertEquals(listOf("sounds/track.mp3"), p.audio)
        assertEquals(
            mapOf(
                "materials/Colour.tex" to TexKind.MATERIALIZE, "materials/photo.tex" to TexKind.MATERIALIZE,
                "materials/sub/inner.tex" to TexKind.MATERIALIZE, "materials/masks/mask.tex" to TexKind.RAW, "materials/dxt.tex" to TexKind.BLOCK_COMPRESSED,
            ),
            p.textures.associate { it.name to it.kind },
        )
    }

    @Test
    fun headerCropUsesTheImageSize() {
        val png = Fixtures.png(12, 10, Fixtures::pattern)
        val tex = Fixtures.tex(texW = 16, texH = 16, imgW = 9, imgH = 7, imageFormat = Tex.IMAGE_PNG, images = listOf(listOf(Fixtures.Mip(12, 10, png))))
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/crop.tex" to tex))
        val (t, size, rgba) = Fixtures.rgbaOf(Fixtures.readMpkg(convert(dir, 1).out).second["materials/crop.tex"]!!)
        assertEquals(Size(9, 7), size)
        assertEquals(9, t.texW); assertEquals(7, t.imgH)
        val full = patternRgba(12, 10)
        val expected = ByteArray(9 * 7 * 4)
        for (y in 0 until 7) System.arraycopy(full, y * 12 * 4, expected, y * 9 * 4, 9 * 4)
        assertArrayEquals(expected, rgba)
    }

    /** A DXT texture made from a known pattern by a tiny encoder: every 4x4 block uses two exact 565 colours. */
    private fun dxtFixture(format: Int, w: Int, h: Int): ByteArray {
        val bw = (w + 3) / 4
        val bh = (h + 3) / 4
        val block = Dxt.blockBytes(format)
        val out = ByteArray(bw * bh * block)
        for (by in 0 until bh) for (bx in 0 until bw) {
            val o = (by * bw + bx) * block
            val co = if (format == Tex.FORMAT_DXT1) o else o + 8
            val c0 = ((bx * 5) and 31 shl 11) or ((by * 9) and 63 shl 5) or 31
            val c1 = 0
            out[co] = c0.toByte(); out[co + 1] = (c0 shr 8).toByte(); out[co + 2] = c1.toByte(); out[co + 3] = (c1 shr 8).toByte()
            out[co + 4] = 0b01_00_01_00; out[co + 5] = 0b00_01_00_01; out[co + 6] = 0; out[co + 7] = 0x55
            if (format == Tex.FORMAT_DXT5) { out[o] = 255.toByte(); out[o + 1] = 0; out[o + 2] = 0b00_001_000.toByte() }
        }
        return out
    }

    @Test
    fun dxtTexturesAreDecodedCroppedAndReduced() {
        val d1 = dxtFixture(Tex.FORMAT_DXT1, 16, 12)
        val d5 = dxtFixture(Tex.FORMAT_DXT5, 16, 12)
        val d5lz = Lz4.compress(d5).let { it.bytes.copyOf(it.length) }
        val tex1 = Fixtures.tex(format = Tex.FORMAT_DXT1, texW = 16, texH = 12, imgW = 14, imgH = 11, images = listOf(listOf(Fixtures.Mip(16, 12, d1), Fixtures.Mip(8, 6, ByteArray(32)))))
        val tex5 = Fixtures.tex(container = "TEXB0003", format = Tex.FORMAT_DXT5, texW = 16, texH = 12, imgW = 16, imgH = 12, images = listOf(listOf(Fixtures.Mip(16, 12, d5lz, lz4 = true, decompressed = d5.size))))
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/d1.tex" to tex1, "materials/d5.tex" to tex5))
        val plan = SceneConverter.plan(dir, decoder)
        assertEquals(Size(14, 11), plan.textures.first { it.name == "materials/d1.tex" }.size)
        assertTrue(plan.textures.first { it.name == "materials/d5.tex" }.reducible)
        assertEquals(Size(16, 12), plan.largestColour)

        val data = Fixtures.readMpkg(convert(dir, 1).out).second
        val (t1, s1, p1) = Fixtures.rgbaOf(data["materials/d1.tex"]!!)
        assertEquals(Size(14, 11), s1); assertEquals(14, t1.texW); assertEquals(11, t1.imgH); assertEquals(1, t1.images[0].size)
        val full1 = Dxt.decode(d1, 16, 12, Tex.FORMAT_DXT1).px
        val crop = ByteArray(14 * 11 * 4)
        for (y in 0 until 11) System.arraycopy(full1, y * 16 * 4, crop, y * 14 * 4, 14 * 4)
        assertArrayEquals(crop, p1)
        val (_, s5, p5) = Fixtures.rgbaOf(data["materials/d5.tex"]!!)
        assertEquals(Size(16, 12), s5)
        assertArrayEquals(Dxt.decode(d5, 16, 12, Tex.FORMAT_DXT5).px, p5)

        val half = Fixtures.readMpkg(convert(dir, 2).out).second
        val (h1, hs1, hp1) = Fixtures.rgbaOf(half["materials/d1.tex"]!!)
        assertEquals(Size(8, 8), hs1); assertEquals(14, h1.texW) // 14 / 2 = 7 -> 8, 11 / 2 = 5 -> 8
        assertArrayEquals(referenceResize(crop, 14, 11, 8, 8), hp1)
    }

    @Test
    fun brokenOrUnknownCompressedTexturesAreCopiedWithANote() {
        val shortDxt = Fixtures.tex(format = Tex.FORMAT_DXT5, texW = 8, texH = 8, images = listOf(listOf(Fixtures.Mip(8, 8, ByteArray(40)))))
        val other = Fixtures.tex(format = 5, texW = 8, texH = 8, images = listOf(listOf(Fixtures.Mip(8, 8, ByteArray(64)))))
        val dir = Fixtures.sceneDir(tmp.newFolder("src"), extraTex = listOf("materials/short.tex" to shortDxt, "materials/other.tex" to other))
        val r = convert(dir, 1)
        val data = Fixtures.readMpkg(r.out).second
        assertArrayEquals(shortDxt, data["materials/short.tex"])
        assertArrayEquals(other, data["materials/other.tex"])
        assertTrue(r.notes.toString(), r.notes.contains("2 textures in a format this converter doesn't convert copied unchanged; they may not show on the phone."))
    }

    @Test
    fun userValuesAreBakedIntoSceneJson() {
        val dir = Fixtures.sceneDir(tmp.newFolder("src"))
        val scene = "{\n\t\"general\" : \n\t{\n\t\t\"clearcolor\" : \"0 0 0\"\n\t},\n\t\"objects\" : \n\t[\n\t\t{\n\t\t\t\"color\" : \n\t\t\t{\n" +
            "\t\t\t\t\"user\" : \"tint\",\n\t\t\t\t\"value\" : \"1.00000 0.00000 0.00000\"\n\t\t\t}\n\t\t}\n\t]\n}"
        val pkg = File(dir, "scene.pkg")
        val entries = java.io.RandomAccessFile(pkg, "r").use { raf -> val p = PkgFormat.read(raf); p.entries.map { it.name to PkgFormat.readEntry(raf, p, it) } }
        pkg.writeBytes(Fixtures.pkg("PKGV0023", entries.map { if (it.first == "scene.json") it.first to scene.toByteArray() else it }))
        File(dir, "project.json").writeText("{\"general\":{\"properties\":{\"tint\":{\"type\":\"color\",\"value\":\"0 1 0.5\"}}},\"preview\":\"preview.jpg\",\"type\":\"scene\"}")
        val r = convert(dir, 2)
        val json = String(Fixtures.readMpkg(r.out).second["scene.json"]!!)
        assertTrue(json, json.contains("\"value\" : \"0.00000 1.00000 0.50000\""))
        assertTrue(json, json.contains("\"texturereduction\" : 2,"))
        assertTrue(r.notes.toString(), r.notes.contains("1 option value from the wallpaper's settings written into the scene."))
        // and off when asked
        val off = SceneConverter.convert(dir, File(tmp.root, "off.mpkg"), File(tmp.root, "w2"), ConvertOptions(bakeUserValues = false), decoder)
        assertArrayEquals(scene.toByteArray(), Fixtures.readMpkg(off.out).second["scene.json"])
    }

    @Test
    fun heavyFullScreenEffectGetsANote() {
        val march = "uniform float g_Time;\nvarying vec2 v_TexCoord;\nvoid main() {\n\tvec3 c = vec3(0.0);\n\tfloat t = 0.1;\n" +
            "\tfor (float i = 0.0; i < 64.0; i++) {\n\t\tvec3 p = vec3(v_TexCoord, 1.0) * t;\n" +
            "\t\tfloat d = abs(length(cos(p.xz + g_Time)) - 0.2) + 0.01;\n" +
            "\t\tc += mix(vec3(1.0), vec3(0.5), smoothstep(-1.0, 1.0, sin(p.y))) / d;\n\t\tt += d;\n\t}\n\tgl_FragColor = vec4(c, 1.0);\n}\n"
        fun sceneWith(size: String) = "{\"general\":{\"orthogonalprojection\":{\"width\":1920,\"height\":1080}},\"objects\":[{\"image\":\"models/a.json\",\"size\":\"$size\"," +
            "\"effects\":[{\"file\":\"effects/glow/effect.json\"}]}]}"
        val effect = "{\"passes\":[{\"material\":\"materials/effects/glow.json\"}]}"
        val material = "{\"passes\":[{\"shader\":\"effects/glow\"}]}"
        fun dirWith(name: String, size: String): File {
            val dir = Fixtures.sceneDir(tmp.newFolder(name))
            val pkg = File(dir, "scene.pkg")
            val entries = java.io.RandomAccessFile(pkg, "r").use { raf -> val p = PkgFormat.read(raf); p.entries.map { it.name to PkgFormat.readEntry(raf, p, it) } }
                .map { if (it.first == "scene.json") it.first to sceneWith(size).toByteArray() else it } +
                listOf("effects/glow/effect.json" to effect.toByteArray(), "materials/effects/glow.json" to material.toByteArray(), "shaders/effects/glow.frag" to march.toByteArray())
            pkg.writeBytes(Fixtures.pkg("PKGV0023", entries))
            return dir
        }
        assertTrue(convert(dirWith("full", "1920.00000 1080.00000"), 1).notes.contains(HeavyShader.NOTE))
        assertFalse(convert(dirWith("small", "300.00000 200.00000"), 1).notes.contains(HeavyShader.NOTE))
    }
}
