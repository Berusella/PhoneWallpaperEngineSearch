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

        // copied unchanged: mask, DXT, plain shader
        val src = PkgFormat.read(File(dir, "scene.pkg"))
        java.io.RandomAccessFile(File(dir, "scene.pkg"), "r").use { raf ->
            for (n in listOf("materials/masks/mask.tex", "materials/dxt.tex", "shaders/effects/fx.vert")) {
                assertArrayEquals(n, PkgFormat.readEntry(raf, src, src.entries.first { it.name == n }), data[n])
            }
        }
        assertTrue(String(data["shaders/effects/fx.frag"]!!).contains("smoothstep(feather, 0.0, v_TexCoord.x)"))
        assertEquals(
            listOf(
                "Sound removed; Wallpaper Engine on Android is silent.",
                "1 compressed (DXT) texture copied unchanged.",
                "1 shader adjusted for the phone's graphics (1 edit).",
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
        assertTrue(r.notes.contains("1 texture kept at full size because it is compressed (DXT)."))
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
        assertEquals(listOf("reading the scene", "texture 1 of 3", "texture 2 of 3", "texture 3 of 3", "writing the package"), seen)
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
        assertEquals(3, p.toMaterialize)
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
}
