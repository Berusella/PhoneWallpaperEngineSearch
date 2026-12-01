package io.github.berusella.wesearch

import android.util.Log
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.ui.MainActivity
import io.github.berusella.wesearch.ui.Tab
import io.github.berusella.wesearch.ui.convert.CONVERT_BUTTON_TAG
import io.github.berusella.wesearch.ui.convert.CONVERT_SHEET_GO_TAG
import io.github.berusella.wesearch.ui.convert.CONVERT_SHEET_TAG
import io.github.berusella.wesearch.ui.downloads.DL_SECTION_DONE_TAG
import io.github.berusella.wesearch.ui.tabTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import weworkshop.mpkg.Lz4
import weworkshop.mpkg.OutputNames
import weworkshop.mpkg.Pixels
import weworkshop.mpkg.PkgFormat
import weworkshop.mpkg.Quality
import weworkshop.mpkg.Rgba
import weworkshop.mpkg.Tex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * The Scene converter on Android with the real decoder (BitmapFactory), on the minified qa build,
 * with a synthetic scene made here (no Workshop content):
 *  - Downloads -> Downloaded -> Convert for phone -> the quality sheet -> Convert, then the row
 *    reads "Converted · Original"; Open in Wallpaper Engine falls back to the Import File hint
 *    (the app is not installed on the emulator); real screenshot emu-convert-downloads.png;
 *  - the package is parsed back: PKGM0020, sorted entries, a PNG texture materialized with exact
 *    straight-alpha RGBA in R, G, B, A order and rows top to bottom (including half-transparent
 *    and fully transparent pixels), the shader patched, the mp3 dropped;
 *  - Half: header keeps the size, the mip is reduced, pixels equal the area filter;
 *  - a stale .part file is removed when the converter loads; Cancel during a big texture leaves
 *    neither a package nor a .part file;
 *  - DXT1 and DXT5 textures encoded here from a known pattern (with transparency) come out as RGBA
 *    within DXT's quantisation of the pattern and equal to mpkg-core's decoder; a user property's
 *    value from project.json is written into scene.json; the revision-2 shader rules ran on a
 *    synthetic shader (tanh, a redefined fract(), gl_Position in a fragment shader);
 *  - time and memory of a 3072 x 1536 texture at Original and Half go to the log.
 */
@RunWith(AndroidJUnit4::class)
class ConvertSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun say(msg: String) = Log.i("WeSmoke", msg)

    private val sceneId = 3_900_000_301L
    private val bigId = 3_900_000_302L
    private val cancelId = 3_900_000_303L

    // ---- tiny file builders ------------------------------------------------------------------

    private fun i32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun cstr(s: String) = s.toByteArray() + 0

    /** A straight-alpha RGBA8 PNG written byte by byte (no Android encoder, so the pixels are exact). */
    private fun png(w: Int, h: Int, rgba: ByteArray): ByteArray = png(w, h) { y, row -> System.arraycopy(rgba, y * w * 4, row, 0, w * 4) }

    /** The same, a row at a time from [row] (big images without a full RGBA copy). */
    private fun png(w: Int, h: Int, row: (Int, ByteArray) -> Unit): ByteArray {
        val z = ByteArrayOutputStream()
        val d = Deflater(6)
        DeflaterOutputStream(z, d, 65536).use { os ->
            val line = ByteArray(w * 4)
            for (y in 0 until h) {
                os.write(0)
                row(y, line)
                os.write(line)
            }
        }
        d.end()
        fun chunk(type: String, data: ByteArray): ByteArray {
            val t = type.toByteArray()
            val crc = CRC32().apply { update(t); update(data) }.value.toInt()
            return be32(data.size) + t + data + be32(crc)
        }
        val ihdr = be32(w) + be32(h) + byteArrayOf(8, 6, 0, 0, 0)
        return byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) +
            chunk("IHDR", ihdr) + chunk("IDAT", z.toByteArray()) + chunk("IEND", ByteArray(0))
    }

    /** x/y colours; every 4th column fully transparent, every 4th + 1 half transparent. */
    private fun pattern(w: Int, h: Int): ByteArray {
        val px = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val o = (y * w + x) * 4
            px[o] = (x * 37).toByte(); px[o + 1] = (y * 53).toByte(); px[o + 2] = ((x + y) * 11).toByte()
            px[o + 3] = when (x % 4) { 0 -> 0; 1 -> 0x80.toByte(); 2 -> 0x10; else -> -1 }
        }
        return px
    }

    private fun texPng(png: ByteArray, w: Int, h: Int): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(cstr("TEXV0005")); o.write(cstr("TEXI0001"))
        for (v in intArrayOf(0, 2, w, h, w, h, 0)) o.write(i32(v))
        o.write(cstr("TEXB0004")); o.write(i32(1)); o.write(i32(Tex.IMAGE_PNG)); o.write(i32(0))
        o.write(i32(1)); o.write(i32(w)); o.write(i32(h)); o.write(i32(0)); o.write(i32(png.size)); o.write(i32(png.size)); o.write(png)
        return o.toByteArray()
    }

    /** Writes the package straight to [f] (no second copy in memory: the test shares the app's heap). */
    private fun pkg(f: File, entries: List<Pair<String, ByteArray>>) = java.io.BufferedOutputStream(java.io.FileOutputStream(f)).use { o ->
        o.write(i32(8)); o.write("PKGV0023".toByteArray()); o.write(i32(entries.size))
        var off = 0
        for ((n, d) in entries) {
            val nb = n.toByteArray()
            o.write(i32(nb.size)); o.write(nb); o.write(i32(off)); o.write(i32(d.size))
            off += d.size
        }
        for ((_, d) in entries) o.write(d)
    }

    private val sceneJson = "{\r\n\t\"general\" : \r\n\t{\r\n\t\t\"ambientcolor\" : \"0.3 0.3 0.3\"\r\n\t},\r\n\t\"objects\" : \r\n\t[\r\n" +
        "\t\t{\r\n\t\t\t\"color\" : \r\n\t\t\t{\r\n\t\t\t\t\"user\" : \"tint\",\r\n\t\t\t\t\"value\" : \"1.00000 0.00000 0.00000\"\r\n\t\t\t},\r\n" +
        "\t\t\t\"name\" : \"Layer\"\r\n\t\t}\r\n\t]\r\n}"
    private val shader = "uniform float feather;\nvarying vec3 v_TexCoord;\nvoid main() {\n\tfloat a = smoothstep(feather, 0, v_TexCoord.x);\n\tgl_FragColor = vec4(a);\n}\n"

    /** A synthetic shader with the three problems revision 2 fixes (not taken from any wallpaper). */
    private val shader2 = "varying vec2 v_TexCoord;\n\nconst float fract(float x) {\n    return x - floor(x);\n}\n\nvec3 glow(vec3 c) {\n    return c * 2.0;\n}\n\n" +
        "void main() {\n    vec3 c = tanh(glow(vec3(v_TexCoord, 1.0)));\n    c -= fract(gl_Position.x) * 0.1;\n    gl_FragColor = vec4(c, 1.0);\n}\n"

    /** The pattern for the DXT textures: smooth colour, alpha 0 on some pixels (DXT1) or a ramp (DXT5). */
    private fun dxtPattern(w: Int, h: Int, ramp: Boolean): ByteArray {
        val px = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val o = (y * w + x) * 4
            px[o] = (x * 16).toByte(); px[o + 1] = (y * 20).toByte(); px[o + 2] = (200 - x * 8).toByte()
            px[o + 3] = if (ramp) (x * 15 + y * 3).toByte() else if ((x + y) % 5 == 0) 0 else -1
        }
        return px
    }

    /** A small DXT1/DXT5 encoder (colour bounding box, nearest palette entry), enough for a test pattern. */
    private fun dxtEncode(px: ByteArray, w: Int, h: Int, dxt5: Boolean): ByteArray {
        val bw = (w + 3) / 4
        val bh = (h + 3) / 4
        val bs = if (dxt5) 16 else 8
        val out = ByteArray(bw * bh * bs)
        fun e5(v: Int) = (v shl 3) or (v shr 2)
        fun e6(v: Int) = (v shl 2) or (v shr 4)
        fun rgb(c: Int) = intArrayOf(e5(c shr 11), e6((c shr 5) and 63), e5(c and 31))
        for (by in 0 until bh) for (bx in 0 until bw) {
            val pix = (0 until 16).map { i ->
                val x = minOf(bx * 4 + (i and 3), w - 1)
                val y = minOf(by * 4 + (i shr 2), h - 1)
                IntArray(4) { k -> px[(y * w + x) * 4 + k].toInt() and 0xff }
            }
            val lo = IntArray(3) { k -> pix.minOf { it[k] } }
            val hi = IntArray(3) { k -> pix.maxOf { it[k] } }
            fun pack(c: IntArray) = ((c[0] shr 3) shl 11) or ((c[1] shr 2) shl 5) or (c[2] shr 3)
            val punch = !dxt5 && pix.any { it[3] < 128 }
            var c0 = pack(hi)
            var c1 = pack(lo)
            if (punch) { val t = c0; c0 = minOf(t, c1); c1 = maxOf(t, c1) } else if (c0 < c1) { val t = c0; c0 = c1; c1 = t }
            val p0 = rgb(c0)
            val p1 = rgb(c1)
            val pal = if (punch || c0 <= c1) {
                listOf(p0, p1, IntArray(3) { (p0[it] + p1[it]) / 2 })
            } else {
                listOf(p0, p1, IntArray(3) { (2 * p0[it] + p1[it]) / 3 }, IntArray(3) { (p0[it] + 2 * p1[it]) / 3 })
            }
            var idx = 0L
            for (i in 0 until 16) {
                val p = pix[i]
                val k = if (punch && p[3] < 128) 3 else pal.indices.minByOrNull { j -> (0 until 3).sumOf { (pal[j][it] - p[it]) * (pal[j][it] - p[it]) } }!!
                idx = idx or (k.toLong() shl (2 * i))
            }
            val o = (by * bw + bx) * bs
            val co = if (dxt5) o + 8 else o
            out[co] = c0.toByte(); out[co + 1] = (c0 shr 8).toByte(); out[co + 2] = c1.toByte(); out[co + 3] = (c1 shr 8).toByte()
            for (b in 0 until 4) out[co + 4 + b] = (idx shr (8 * b)).toByte()
            if (dxt5) {
                val a0 = pix.maxOf { it[3] }
                val a1 = pix.minOf { it[3] }
                val ap = IntArray(8)
                ap[0] = a0; ap[1] = a1
                for (i in 1..6) ap[i + 1] = ((7 - i) * a0 + i * a1) / 7
                var bits = 0L
                for (i in 0 until 16) {
                    val k = if (a0 == a1) 0 else (0 until 8).minByOrNull { Math.abs(ap[it] - pix[i][3]) }!!
                    bits = bits or (k.toLong() shl (3 * i))
                }
                out[o] = a0.toByte(); out[o + 1] = a1.toByte()
                for (b in 0 until 6) out[o + 2 + b] = (bits shr (8 * b)).toByte()
            }
        }
        return out
    }

    private data class DxtCase(val name: String, val pattern: ByteArray, val encoded: ByteArray, val format: Int)

    private fun texDxt(data: ByteArray, format: Int, w: Int, h: Int): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(cstr("TEXV0005")); o.write(cstr("TEXI0001"))
        val tw = (w + 3) / 4 * 4
        val th = (h + 3) / 4 * 4
        for (v in intArrayOf(format, 2, tw, th, w, h, 0)) o.write(i32(v))
        o.write(cstr("TEXB0003")); o.write(i32(1)); o.write(i32(-1))
        o.write(i32(1)); o.write(i32(tw)); o.write(i32(th)); o.write(i32(0)); o.write(i32(data.size)); o.write(i32(data.size)); o.write(data)
        return o.toByteArray()
    }

    private fun writeScene(root: File, id: Long, title: String, textures: List<Pair<String, ByteArray>>) {
        val dir = File(root, id.toString()).apply { mkdirs() }
        val entries = listOf("scene.json" to sceneJson.toByteArray()) + textures +
            listOf("shaders/effects/fx.frag" to shader.toByteArray(), "shaders/effects/fx2.frag" to shader2.toByteArray(), "sounds/loop.mp3" to ByteArray(1000) { 7 })
        pkg(File(dir, "scene.pkg"), entries)
        File(dir, "project.json").writeText(
            "{\n\t\"file\" : \"scene.json\",\n\t\"general\" : {\n\t\t\"properties\" : {\n\t\t\t\"tint\" : { \"type\" : \"color\", \"value\" : \"0 1 0.5\" }\n\t\t}\n\t},\n" +
                "\t\"preview\" : \"preview.png\",\n\t\"title\" : \"$title\",\n\t\"type\" : \"scene\"\n}",
        )
        File(dir, "preview.png").writeBytes(png(8, 8, ByteArray(256) { -1 }))
    }

    private fun read(f: File): Map<String, ByteArray> = RandomAccessFile(f, "r").use { raf ->
        val p = PkgFormat.read(raf)
        check(p.version == "PKGM0020") { "version ${p.version}" }
        val names = p.entries.map { it.name }
        check(names == names.sortedWith(compareBy<String> { it.lowercase() }.thenBy { it })) { "entries not sorted: $names" }
        p.entries.associate { it.name to PkgFormat.readEntry(raf, p, it) }
    }

    private fun mipRgba(tex: ByteArray): Triple<weworkshop.mpkg.TexInfo, weworkshop.mpkg.Size, ByteArray> {
        val t = Tex.parse(tex)
        val m = t.images[0][0]
        val raw = if (m.lz4 == 1) Lz4.decompress(tex, m.dataOff, m.dataLen, m.decompressed) else tex.copyOfRange(m.dataOff, m.dataOff + m.dataLen)
        return Triple(t, weworkshop.mpkg.Size(m.w, m.h), raw)
    }

    private fun waitIdle(graph: AppGraph, ms: Long = 120_000) {
        val end = System.currentTimeMillis() + ms
        while (graph.conversions.state.value.busy && System.currentTimeMillis() < end) Thread.sleep(50)
        if (graph.conversions.state.value.busy) throw AssertionError("conversion still busy after $ms ms")
    }

    private fun lastLog(prefix: String) = AppLog.lines.value.lastOrNull { it.contains(prefix) } ?: "(no log line)"

    @Test
    fun convertsOnTheDevice() {
        val graph = WeApp.graph(compose.activity)
        val base = compose.activity.getExternalFilesDir(null)!!
        val root = File(base, WorkshopPaths.FOLDER).apply { deleteRecursively(); mkdirs() }
        val out = File(base, AppGraph.MPKG_FOLDER).apply { deleteRecursively(); mkdirs() }
        val rootBefore = graph.downloadRoot.value
        val outBefore = graph.mpkgDir.value
        val rt = Runtime.getRuntime()
        say("convert: heap max ${rt.maxMemory() / 1_048_576} MB, screen long edge ${graph.screenLongEdgePx} px")

        val w = 64
        val h = 32
        val pixels = pattern(w, h)
        // DXT: 14 x 11 pictures in 16 x 12 blocks (the converter cuts them to the image size)
        val dw = 14
        val dh = 11
        val p1 = dxtPattern(dw, dh, ramp = false)
        val p5 = dxtPattern(dw, dh, ramp = true)
        // (the encoder repeats the edge pixels into the padding, so 14 x 11 fills 4 x 3 blocks like 16 x 12)
        val enc1 = dxtEncode(p1, dw, dh, dxt5 = false)
        val enc5 = dxtEncode(p5, dw, dh, dxt5 = true)
        writeScene(
            root, sceneId, "Synthetic scene",
            listOf(
                "materials/pattern.tex" to texPng(png(w, h, pixels), w, h),
                "materials/dxt1.tex" to texDxt(enc1, Tex.FORMAT_DXT1, dw, dh),
                "materials/dxt5.tex" to texDxt(enc5, Tex.FORMAT_DXT5, dw, dh),
            ),
        )
        graph.downloadRoot.value = root
        graph.mpkgDir.value = out
        graph.library.rescanSoon()
        try {
            // ---- a stale .part goes when the converter loads
            val stale = File(out, ".$sceneId - old.mpkg.part").apply { writeText("half a file") }
            graph.conversions.load()
            if (stale.exists()) throw AssertionError("stale .part file not removed")
            say("convert: stale .part removed at load")

            // ---- the UI path: Downloads -> Downloaded -> Convert for phone -> sheet -> Convert
            compose.onNodeWithTag(tabTag(Tab.DOWNLOADS)).performClick()
            compose.onNodeWithTag(DL_SECTION_DONE_TAG).performClick()
            compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodesWithTag(CONVERT_BUTTON_TAG).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(CONVERT_BUTTON_TAG).performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(CONVERT_SHEET_TAG).fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Biggest picture now", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(800)
            compose.waitForIdle()
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/emu-convert-sheet.png").close()
            Thread.sleep(1_000)
            val t0 = System.currentTimeMillis()
            compose.onNodeWithTag(CONVERT_SHEET_GO_TAG).performClick()
            compose.waitUntil(timeoutMillis = 60_000) {
                val s = graph.conversions.state.value
                !s.busy && (s.records[sceneId] != null || s.failures[sceneId] != null)
            }
            graph.conversions.state.value.failures[sceneId]?.let { throw AssertionError("conversion failed: ${it.reason}") }
            val file = File(out, OutputNames.fileName(sceneId, "Synthetic scene"))
            if (!file.isFile) throw AssertionError("no ${file.name} in ${out.list()?.toList()}")
            say("convert: UI path done in ${System.currentTimeMillis() - t0} ms, ${file.name} ${file.length()} B; ${lastLog("Converter: $sceneId done")}")
            graph.library.rescanSoon()
            compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodes(hasText("Converted · Original", substring = true)).fetchSemanticsNodes().isNotEmpty() }

            // ---- the package, parsed back
            val data = read(file)
            if (data.keys.any { it.endsWith(".mp3") }) throw AssertionError("audio was not dropped")
            if (!data.containsKey("project.json") || !data.containsKey("preview.png")) throw AssertionError("project.json or preview missing: ${data.keys}")
            if (!String(data["shaders/effects/fx.frag"]!!).contains("smoothstep(feather, 0.0, v_TexCoord.x)")) throw AssertionError("shader not patched")
            val (t, size, rgba) = mipRgba(data["materials/pattern.tex"]!!)
            if (size != weworkshop.mpkg.Size(w, h) || t.texW != w || t.imgH != h || t.format != 0 || t.imageFormat != -1) {
                throw AssertionError("header/mip: tex ${t.texW}x${t.texH} img ${t.imgW}x${t.imgH} mip $size fmt ${t.format} ifmt ${t.imageFormat}")
            }
            var diffs = 0
            for (i in pixels.indices) {
                // fully transparent pixels: Android may not keep their colour; only alpha must be 0 there
                val transparent = pixels[i - i % 4 + 3] == 0.toByte()
                if (transparent && i % 4 != 3) continue
                if (pixels[i] != rgba[i]) diffs++
            }
            val half = (2 * w + 1) * 4 // x = 1, y = 2: alpha 0x80
            say(
                "convert: pixels ${if (diffs == 0) "IDENTICAL" else "$diffs bytes differ"} (straight alpha, RGBA order, rows top down); " +
                    "pixel(1,2) = ${(0 until 4).map { rgba[half + it].toInt() and 0xff }} expected ${(0 until 4).map { pixels[half + it].toInt() and 0xff }}; " +
                    "pixel(3,31) = ${(0 until 4).map { rgba[(31 * w + 3) * 4 + it].toInt() and 0xff }}",
            )
            if (diffs != 0) throw AssertionError("$diffs pixel bytes differ")

            // ---- DXT1 / DXT5: decoded, cut to 14 x 11, within the encoding's error of the pattern
            for ((name, pat, enc, fmt) in listOf(DxtCase("materials/dxt1.tex", p1, enc1, Tex.FORMAT_DXT1), DxtCase("materials/dxt5.tex", p5, enc5, Tex.FORMAT_DXT5))) {
                val (tx, sx, got) = mipRgba(data[name]!!)
                if (sx != weworkshop.mpkg.Size(dw, dh) || tx.texW != dw || tx.format != 0) throw AssertionError("$name: mip $sx header ${tx.texW}x${tx.texH} fmt ${tx.format}")
                val full = weworkshop.mpkg.Dxt.decode(enc, 16, 12, fmt).px
                var same = true
                var worstColour = 0
                var worstAlpha = 0
                for (y in 0 until dh) for (x in 0 until dw) for (k in 0 until 4) {
                    val g = got[(y * dw + x) * 4 + k].toInt() and 0xff
                    if (g != (full[(y * 16 + x) * 4 + k].toInt() and 0xff)) same = false
                    val e = pat[(y * dw + x) * 4 + k].toInt() and 0xff
                    val transparent = (pat[(y * dw + x) * 4 + 3].toInt() and 0xff) == 0 && fmt == Tex.FORMAT_DXT1
                    if (k == 3) worstAlpha = maxOf(worstAlpha, Math.abs(g - e)) else if (!transparent) worstColour = maxOf(worstColour, Math.abs(g - e))
                }
                say("convert: $name -> ${sx}, ${if (same) "equal to mpkg-core's decoder" else "DIFFERS from mpkg-core's decoder"}; largest error against the pattern: colour $worstColour, alpha $worstAlpha")
                if (!same) throw AssertionError("$name differs from the decoder")
                if (worstColour > 48) throw AssertionError("$name colour error $worstColour")
                if (worstAlpha > (if (fmt == Tex.FORMAT_DXT1) 0 else 12)) throw AssertionError("$name alpha error $worstAlpha")
            }

            // ---- option value and shader rules
            val sceneOut = String(data["scene.json"]!!)
            val baked = sceneOut.contains("\"value\" : \"0.00000 1.00000 0.50000\"")
            val fx2 = String(data["shaders/effects/fx2.frag"]!!)
            val rules = listOf("_we_tanh(glow", "gl_FragCoord.x", "removed redefinition of built-in fract()").filter { it in fx2 }
            val notes = graph.conversions.state.value.records[sceneId]?.notes.orEmpty()
            say("convert: scene.json tint ${if (baked) "BAKED from project.json" else "NOT baked"}; shader rules seen: $rules; notes: $notes")
            if (!baked) throw AssertionError("user value not baked: $sceneOut")
            if (rules.size != 3) throw AssertionError("shader rules missing: $fx2")
            if (graph.conversions.state.value.records[sceneId]?.revision != weworkshop.mpkg.SceneConverter.REVISION) throw AssertionError("revision not recorded")

            // ---- Open in Wallpaper Engine: not installed here, so the Import File hint
            // The "Converting for the phone" toast sits over the list's bottom; wait for it to go first.
            compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodes(hasText("Converting for the phone")).fetchSemanticsNodes().isEmpty() }
            compose.onNode(hasText("Open in Wallpaper Engine")).performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodes(hasText("tap Import File", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            say("convert: Open in Wallpaper Engine -> ${lastLog("Open in Wallpaper Engine")}")
            Thread.sleep(600)
            compose.waitForIdle()
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/emu-convert-downloads.png").close()
            Thread.sleep(1_000)

            // ---- Half through the manager
            graph.conversions.start(ConvertRequest(sceneId, "Synthetic scene", Quality.HALF))
            waitIdle(graph)
            val (th, sh, rh) = mipRgba(read(file)["materials/pattern.tex"]!!)
            val expect = Pixels.resizeArea(Rgba(w, h, pixels), Pixels.reduce(w, 2), Pixels.reduce(h, 2))
            var hd = 0
            for (i in expect.px.indices) {
                if (expect.px[i - i % 4 + 3] == 0.toByte() && i % 4 != 3) continue
                if (expect.px[i] != rh[i]) hd++
            }
            say("convert: half -> header ${th.texW}x${th.texH}, mip $sh, ${if (hd == 0) "pixels IDENTICAL to the area filter" else "$hd bytes differ"}; scene.json ${if (String(read(file)["scene.json"]!!).contains("\"texturereduction\" : 2")) "has" else "LACKS"} texturereduction 2")
            if (th.texW != w || sh != weworkshop.mpkg.Size(32, 16) || hd != 0) throw AssertionError("half size wrong")

            // ---- time and memory with a big texture
            // 3072 x 1536 (19 MB as RGBA): the test shares the emulator's 192 MB heap with the whole app
            val bw = 3072
            val bh = 1536
            // smooth gradients with a little noise: a realistic PNG size, built a row at a time
            var seed = 12345
            val bigPng = png(bw, bh) { y, line ->
                for (x in 0 until bw) {
                    seed = seed * 1103515245 + 12345
                    val n = (seed ushr 28) and 3
                    line[x * 4] = ((x shr 4) + n).toByte(); line[x * 4 + 1] = ((y shr 3) + n).toByte(); line[x * 4 + 2] = ((x + y) shr 5).toByte(); line[x * 4 + 3] = -1
                }
            }
            writeScene(root, bigId, "Big scene", listOf("materials/big.tex" to texPng(bigPng, bw, bh)))
            for (q in listOf(Quality.ORIGINAL, Quality.HALF)) {
                val s0 = System.currentTimeMillis()
                graph.conversions.start(ConvertRequest(bigId, "Big scene", q))
                waitIdle(graph)
                graph.conversions.state.value.failures[bigId]?.let { throw AssertionError("big ${q.label} failed: ${it.reason}") }
                say("convert: big ${bw}x$bh (PNG ${bigPng.size / 1024} KB) at ${q.label}: ${System.currentTimeMillis() - s0} ms; ${lastLog("Converter: $bigId done")}")
            }

            // ---- cancel during a big texture
            writeScene(root, cancelId, "Cancel me", (1..3).map { "materials/c$it.tex" to texPng(bigPng, bw, bh) })
            // Half: each texture is still read and decoded at full size, but the heap the check asks for is smaller.
            System.gc()
            graph.conversions.start(ConvertRequest(cancelId, "Cancel me", Quality.HALF))
            compose.waitUntil(timeoutMillis = 30_000) {
                val st = graph.conversions.state.value
                st.running?.progress?.step == weworkshop.mpkg.ConvertProgress.Step.TEXTURE || !st.busy
            }
            graph.conversions.state.value.failures[cancelId]?.let { throw AssertionError("the cancel scene failed before it could be cancelled: ${it.reason}") }
            graph.conversions.cancel(cancelId)
            waitIdle(graph)
            val left = out.list()!!.filter { it.startsWith("$cancelId") || it.startsWith(".$cancelId") }
            say("convert: cancel -> files left for it: $left; ${lastLog("Converter: $cancelId")}")
            if (left.isNotEmpty()) throw AssertionError("cancel left $left")
            if (File(compose.activity.cacheDir, "mpkg-work").exists()) throw AssertionError("spool folder left behind")
        } finally {
            graph.conversions.cancelAll()
            waitIdle(graph)
            graph.downloadRoot.value = rootBefore
            graph.mpkgDir.value = outBefore
            graph.library.rescanSoon()
            root.deleteRecursively()
            out.deleteRecursively()
        }
    }
}
