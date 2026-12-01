package weworkshop.mpkg

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale

/*
 * Desktop Wallpaper Engine Scene (scene.pkg + project.json + preview) -> Android `.mpkg`.
 *
 * A port of the experiment's Converter.java, whose outputs for two scenes were imported into the
 * official Android app and work. That file follows community reverse engineering (all MIT):
 *   - ReZe20/repkg-Re  MobileTextureMaterializer.cs: which textures are decoded to RGBA, WE's size
 *     formula, straight alpha, header sizes, LZ4 only when it pays, audio dropped
 *   - ReZe20/repkg-Re  ShaderCompatPatcher.cs via MacroCN/we-mpkg src/shadercompat.js
 *   - MacroCN/we-mpkg  src/pkgformat.js, src/tex.js (container and TEX layouts)
 *   - ChEnLeo-7/WallHub2.0-For-Android  MpkgFormat.kt (entry order), WorkshopConverter.kt
 *     (common_blur rule), StreamingSceneJson.kt ("texturereduction" in scene.json "general")
 * It is not an official format description.
 *
 * Where this port deliberately differs from Converter.java (none of it touches the two proven
 * scenes): a texture it can't parse stops the conversion instead of being copied; animated (GIF)
 * textures are copied unchanged and never resized; the preview must be a plain file name next to
 * project.json; the mip data is never copied into a second array (the output bytes are the same).
 *
 * Revision 2 adds what the experiment's Converter2.java and postprocess.py did for two more
 * scenes that then worked on the phone: DXT textures decoded to RGBA ([Dxt]; now also reduced at
 * Half and Quarter, which the experiment didn't try), more shader rules (ShaderRulesExt.kt), and
 * the user properties' values copied into scene.json ([UserValues]). [HeavyShader] adds a note
 * for scenes that are likely too slow.
 *
 * Memory: one texture at a time. Converted entries are spooled to files in [ConvertRequest.work];
 * the container is written at the end (to a `.part` file, renamed when complete).
 */

/** What a texture entry turns into. */
enum class TexKind {
    /** Embedded PNG/JPEG: decoded to raw RGBA8, reduced when asked. */
    MATERIALIZE,

    /**
     * DXT1/3/5: decoded to raw RGBA8 like [MATERIALIZE] (the phone's GPU has no DXT), reduced when
     * asked. Until converter revision 2 these were copied unchanged and did not show on the phone.
     */
    BLOCK_COMPRESSED,

    /** Raw RGBA8, R8, RG88 masks: copied unchanged (the phone reads them as they are). */
    RAW,

    /** Another compressed or unknown pixel format, or DXT data of the wrong size: copied unchanged, with a note. */
    UNSUPPORTED,

    /** Video texture: copied unchanged. */
    VIDEO,

    /** GIF / frame-table texture: copied unchanged, never reduced. */
    ANIMATED,
    ;

    /** Decoded to raw RGBA8 (and reduced when asked). */
    val decodes: Boolean get() = this == MATERIALIZE || this == BLOCK_COMPRESSED
}

/** One texture as the plan found it. [size] is the largest image after the header crop (null when not decoded). */
data class PlannedTexture(
    val name: String,
    val kind: TexKind,
    val size: Size?,
    val entryBytes: Long,
    /** The largest embedded image's encoded bytes once LZ4 is undone (memory estimate). */
    val payloadBytes: Long,
    val images: Int,
    /** A colour texture a reduction resizes (MATERIALIZE or BLOCK_COMPRESSED, directly under materials/). */
    val reducible: Boolean,
)

/** What a scene folder holds, read before anything is written: the quality sheet, Auto and the admission check use it. */
class ScenePlan(
    val pkgVersion: String,
    val entries: Int,
    val pkgBytes: Long,
    val textures: List<PlannedTexture>,
    val audio: List<String>,
    val hasSceneJson: Boolean,
) {
    /** The biggest colour texture (the one Auto and the sheet's sizes are about). */
    val largestColour: Size? get() = textures.filter { it.reducible && it.size != null }.maxByOrNull { it.size!!.longEdge.toLong() * 100_000 + minOf(it.size.width, it.size.height) }?.size

    /** [largestColour] after a reduction by [divisor]. */
    fun largestAfter(divisor: Int): Size? = largestColour?.let { Pixels.reduce(it, divisor) }

    /** Textures decoded to RGBA (embedded PNG/JPEG and DXT): the "texture 3 of 6" count. */
    val toMaterialize: Int get() = textures.count { it.kind.decodes }
}

/** A problem that stops a conversion, in plain words for the user. */
class ConvertException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The user (or the app) cancelled. */
class ConvertCancelledException : Exception("cancelled")

/** Where a running conversion is, for "Converting · texture 3 of 6". */
data class ConvertProgress(val step: Step, val index: Int = 0, val total: Int = 0) {
    enum class Step { READING, TEXTURE, WRITING }

    /** 0..1, roughly: reading 5 %, textures up to 85 %, writing the rest. */
    val fraction: Float
        get() = when (step) {
            Step.READING -> 0.02f
            Step.TEXTURE -> 0.05f + 0.8f * (if (total > 0) (index - 1).coerceAtLeast(0).toFloat() / total else 0f)
            Step.WRITING -> 0.9f
        }

    /** "Reading the scene", "texture 3 of 6", "Writing the package". */
    val text: String
        get() = when (step) {
            Step.READING -> "reading the scene"
            Step.TEXTURE -> "texture $index of $total"
            Step.WRITING -> "writing the package"
        }
}

class ConvertOptions(
    /** 1 = original size, 2 = half, 4 = quarter (colour textures only). */
    val divisor: Int = 1,
    /** LZ4-compress converted mips when that makes them smaller (both forms work on the phone). */
    val lz4: Boolean = true,
    val shaderPatch: Boolean = true,
    /** Copy the user properties' values from project.json into scene.json ([UserValues]). */
    val bakeUserValues: Boolean = true,
    /** Audio is dropped by default: Wallpaper Engine on Android is silent, and all reference tools drop it. */
    val keepAudio: Boolean = false,
    val magic: String = PkgFormat.MOBILE_MAGIC,
    /** True when the decoder keeps its decoded image on the Java heap (ImageIO); Android's bitmaps live outside it. */
    val decodedOnHeap: Boolean = false,
) {
    init {
        require(divisor in setOf(1, 2, 4)) { "divisor must be 1, 2 or 4" }
        require(magic.matches(Regex("PKGM[0-9]{4}"))) { "bad magic $magic" }
    }
}

class ConvertResult(
    val out: File,
    val bytes: Long,
    val divisor: Int,
    /** Plain-language notes for the user ("Sound removed; ..."). */
    val notes: List<String>,
    /** One line per changed or dropped entry, and the shader rules that fired. */
    val log: List<String>,
    /** The largest colour texture as written. */
    val largest: Size?,
    val elapsedMs: Long,
    val peakHeapBytes: Long,
)

/** The callbacks of one conversion. All optional. */
interface ConvertListener {
    fun progress(p: ConvertProgress) {}

    /** Polled often; true stops the conversion with [ConvertCancelledException]. */
    fun isCancelled(): Boolean = false

    fun log(line: String) {}
}

object SceneConverter {
    const val SCENE_PKG = "scene.pkg"
    const val PROJECT_JSON = "project.json"

    /**
     * The converter's behaviour version, kept with every converted file so the app can tell which
     * files an older version made. 1: 0.9 (DXT copied, two shader rules). 2: DXT decoded to RGBA,
     * seven more shader rules, user-property values copied into scene.json, the heavy-scene note.
     */
    const val REVISION = 2

    /** Dropped unless asked otherwise (WallHub2.0's list). */
    val AUDIO_EXT = setOf("mp3", "wav", "ogg", "flac", "aac", "m4a")

    /** scene.json and project.json are a few KB to a few hundred KB; a larger one is refused before it is read. */
    const val MAX_JSON_FILE = 32L * 1024 * 1024

    /** At most this many bytes of effect and material JSON are kept for the heavy-scene check. */
    const val MAX_JSON_CACHE = 16L * 1024 * 1024

    private val PREVIEW = Regex("\"preview\"\\s*:\\s*\"([^\"]+)\"")

    /**
     * Which textures a reduction resizes. WallHub2.0 only reduces "official visual" textures, a
     * file directly under materials/; repkg-Re reduces every materialized texture. Converter.java
     * uses the intersection.
     */
    fun isReducible(path: String): Boolean {
        val n = path.replace('\\', '/').lowercase(Locale.ROOT)
        return n.startsWith("materials/") && n.indexOf('/', "materials/".length) < 0
    }

    // ---- plan -------------------------------------------------------------------------------

    /**
     * Reads [dir]'s scene.pkg (read-only) and every texture's header and embedded image size.
     * Throws [ConvertException] for a missing or unreadable package and for a texture this code
     * doesn't understand, so nothing is written for such an item.
     */
    fun plan(dir: File, decoder: ImageDecoder, checkCancelled: () -> Unit = {}): ScenePlan {
        val pkgFile = File(dir, SCENE_PKG)
        if (!pkgFile.isFile) throw ConvertException("scene.pkg is missing in the item folder.")
        RandomAccessFile(pkgFile, "r").use { f ->
            val p = try {
                PkgFormat.read(f)
            } catch (e: Exception) {
                throw ConvertException("scene.pkg can't be read (${e.message ?: e.javaClass.simpleName}).", e)
            }
            val textures = ArrayList<PlannedTexture>()
            val audio = ArrayList<String>()
            var scene = false
            for (e in p.entries) {
                checkCancelled()
                if (PkgFormat.unsafeName(e.name)) throw ConvertException("scene.pkg has an entry with an unsafe name (${printableName(e.name)}). Nothing was written.")
                val ext = PkgFormat.extension(e.name)
                if (e.name.lowercase(Locale.ROOT) == "scene.json") scene = true
                if (ext in AUDIO_EXT) audio += e.name
                if (ext != "tex") continue
                try {
                    // Only the headers first; the data is read only for a texture whose image size is needed.
                    val t = parseTex(f, p, e)
                    textures += planTexture(e, if (kindOf(t) == TexKind.MATERIALIZE) readEntry(f, p, e) else null, t, decoder)
                } catch (oom: OutOfMemoryError) {
                    throw ConvertException("Not enough memory to read the texture ${e.name}.")
                }
            }
            return ScenePlan(p.version, p.entries.size, pkgFile.length(), textures, audio, scene)
        }
    }

    private fun readEntry(f: RandomAccessFile, p: Pkg, e: PkgEntry): ByteArray = try {
        PkgFormat.readEntry(f, p, e)
    } catch (x: ArithmeticException) {
        throw ConvertException("${e.name} is too large to convert.")
    }

    /** The texture entry's headers, read from the package without loading its data. */
    private fun parseTex(f: RandomAccessFile, p: Pkg, e: PkgEntry): TexInfo {
        if (e.size > Int.MAX_VALUE) throw ConvertException("${e.name} is too large to convert.")
        return try {
            Tex.parse(f, p.dataStart + e.offset, e.size.toInt())
        } catch (x: TexFormatException) {
            throw ConvertException("The texture ${e.name} uses a format this converter doesn't know (${x.message}). Nothing was written.", x)
        }
    }

    /** The pixel formats copied unchanged because the phone reads them: RGBA8888, RG88, R8. */
    private val RAW_FORMATS = setOf(Tex.FORMAT_RGBA8888, 8, 9)

    private fun kindOf(t: TexInfo): TexKind = when {
        t.isVideo -> TexKind.VIDEO
        t.isAnimated -> TexKind.ANIMATED
        t.isPassthrough -> TexKind.MATERIALIZE
        t.isBlockCompressed -> if (dxtDecodable(t)) TexKind.BLOCK_COMPRESSED else TexKind.UNSUPPORTED
        t.format in RAW_FORMATS -> TexKind.RAW
        else -> TexKind.UNSUPPORTED
    }

    /** Every image's first mip holds exactly the bytes its DXT size needs (LZ4 counted as undone). */
    private fun dxtDecodable(t: TexInfo): Boolean = t.images.isNotEmpty() && t.images.all { mips ->
        val m = mips.firstOrNull() ?: return@all false
        m.w > 0 && m.h > 0 && (if (m.lz4 == 1) m.decompressed else m.dataLen).toLong() == Dxt.payloadBytes(t.format, m.w, m.h)
    }

    /** The size a decoded DXT image is cut to: the header's image size where it is smaller (Converter2, WallHub2.0 cropRgba). */
    private fun dxtCrop(t: TexInfo, m: TexMip): Size =
        Size(minOf(if (t.imgW > 0) t.imgW else m.w, m.w), minOf(if (t.imgH > 0) t.imgH else m.h, m.h))

    /** [src]: the entry's bytes, needed (and read) only for a [TexKind.MATERIALIZE] texture. */
    private fun planTexture(e: PkgEntry, src: ByteArray?, t: TexInfo, decoder: ImageDecoder): PlannedTexture {
        val kind = kindOf(t)
        if (kind == TexKind.BLOCK_COMPRESSED) {
            var largest: Size? = null
            var payload = 0L
            for (mips in t.images) {
                val m = mips[0]
                payload = maxOf(payload, Dxt.payloadBytes(t.format, m.w, m.h))
                val s = dxtCrop(t, m)
                if (largest == null || s.width.toLong() * s.height > largest.width.toLong() * largest.height) largest = s
            }
            return PlannedTexture(e.name, kind, largest, e.size, payload, t.images.size, reducible = isReducible(e.name))
        }
        if (kind != TexKind.MATERIALIZE || src == null) {
            return PlannedTexture(e.name, kind, null, e.size, 0, t.images.size, reducible = false)
        }
        var largest: Size? = null
        var payload = 0L
        for (mips in t.images) {
            if (mips.isEmpty()) throw ConvertException("The texture ${e.name} has an image without data.")
            val m = mips[0]
            val bytes: ByteArray
            val off: Int
            val len: Int
            if (m.lz4 == 1) {
                bytes = lz4(e.name, src, m)
                off = 0
                len = bytes.size
            } else {
                bytes = src
                off = m.dataOff
                len = m.dataLen
            }
            payload = maxOf(payload, len.toLong())
            val b = try {
                decoder.bounds(bytes, off, len)
            } catch (x: Exception) {
                // A damaged image (ImageIO throws IIOException for a cut-off PNG header).
                throw ConvertException("The image inside ${e.name} can't be read (${x.message ?: x.javaClass.simpleName}).", x)
            } ?: throw ConvertException("The image inside ${e.name} can't be read (not a PNG or JPEG this phone decodes).")
            val s = cropped(t, b)
            if (largest == null || s.width.toLong() * s.height > largest.width.toLong() * largest.height) largest = s
        }
        return PlannedTexture(e.name, kind, largest, e.size, payload, t.images.size, reducible = isReducible(e.name))
    }

    private fun lz4(name: String, src: ByteArray, m: TexMip): ByteArray = try {
        Lz4.decompress(src, m.dataOff, m.dataLen, m.decompressed)
    } catch (x: Exception) {
        throw ConvertException("The texture $name has damaged LZ4 data.", x)
    }

    /**
     * The header crop: the decoded image becomes the header's image size when that is smaller
     * (we-mpkg). The JPEG in a 2048 x 2048 desktop texture is often 1080 x 1920; nothing is cut then.
     */
    private fun cropped(t: TexInfo, decoded: Size): Size =
        if (t.imgW > 0 && t.imgH > 0 && t.imgW <= decoded.width && t.imgH <= decoded.height &&
            (t.imgW != decoded.width || t.imgH != decoded.height)
        ) {
            Size(t.imgW, t.imgH)
        } else {
            decoded
        }

    // ---- convert ----------------------------------------------------------------------------

    /**
     * Converts the scene in [dir] (read-only) to [out]. [work] is a scratch folder for spooled
     * entries (this run's files are deleted afterwards, and the folder too when that leaves it
     * empty; other files in it are never touched). [plan] may come from [plan] already. Throws
     * [ConvertException] with a plain reason, or [ConvertCancelledException]; in both cases
     * nothing is left at [out]'s part file and an existing [out] is untouched.
     */
    fun convert(
        dir: File,
        out: File,
        work: File,
        opts: ConvertOptions,
        decoder: ImageDecoder,
        listener: ConvertListener = object : ConvertListener {},
        plan: ScenePlan? = null,
    ): ConvertResult {
        val t0 = System.nanoTime()
        val heap = HeapMeter()
        val check = { if (listener.isCancelled()) throw ConvertCancelledException() }
        listener.progress(ConvertProgress(ConvertProgress.Step.READING))
        val pl = plan ?: plan(dir, decoder, check)
        val projectFile = File(dir, PROJECT_JSON)
        if (!projectFile.isFile) throw ConvertException("project.json is missing in the item folder.")
        if (opts.divisor > 1 && !pl.hasSceneJson) throw ConvertException("This scene has no scene.json, so a smaller size can't be recorded. Convert at Original.")
        work.mkdirs()
        val spooled = ArrayList<File>()
        try {
            val r = convertEntries(dir, pl, work, opts, decoder, listener, check, heap, spooled)
            listener.progress(ConvertProgress(ConvertProgress.Step.WRITING))
            out.parentFile?.mkdirs()
            MpkgWriter.write(r.outs, out, opts.magic, check)
            heap.sample()
            val ms = (System.nanoTime() - t0) / 1_000_000
            return ConvertResult(out, out.length(), opts.divisor, r.notes, r.log, r.largest, ms, heap.peak)
        } finally {
            // Only this run's own files: [work] may be a folder the user named (the CLI's --work).
            for (f in spooled) f.delete()
            work.delete() // only if empty

        }
    }

    private class Entries(val outs: List<OutEntry>, val notes: List<String>, val log: List<String>, val largest: Size?)

    private class HeapMeter {
        var peak = 0L
        fun sample() {
            val r = Runtime.getRuntime()
            peak = maxOf(peak, r.totalMemory() - r.freeMemory())
        }
    }

    private fun convertEntries(
        dir: File,
        pl: ScenePlan,
        work: File,
        opts: ConvertOptions,
        decoder: ImageDecoder,
        listener: ConvertListener,
        check: () -> Unit,
        heap: HeapMeter,
        spooled: MutableList<File>,
    ): Entries {
        val pkgFile = File(dir, SCENE_PKG)
        val outs = ArrayList<OutEntry>()
        val log = ArrayList<String>()
        fun note(line: String) {
            log += line
            listener.log(line)
        }
        var spool = 0
        var texIndex = 0
        val total = pl.toMaterialize
        var dropped = 0
        var shadersChanged = 0
        var decodedDxt = 0
        var unsupported = 0
        var baked = 0
        var bakeFailed = false
        var shadersSkipped = 0
        var keptAnimated = 0
        var keptVideo = 0
        var keptNotReducible = 0
        var largest: Size? = null
        val names = HashSet<String>()
        val projectFile = File(dir, PROJECT_JSON)
        if (projectFile.length() > MAX_JSON_FILE) throw ConvertException("project.json is too large (${Admission.mb(projectFile.length())}).")
        val projectBytes = projectFile.readBytes()
        // For the heavy-scene check: effect and material files, scene.json, heavy fragment shaders.
        val jsonTexts = HashMap<String, String>()
        var jsonBytes = 0L
        var sceneText: String? = null
        val heavy = LinkedHashMap<String, HeavyShader.Finding>()

        fun spoolFile(): File {
            // A new name each time, so a file already in [work] is never overwritten.
            val f = File.createTempFile(String.format(Locale.ROOT, "spool%03d-", spool++), ".bin", work)
            spooled += f
            return f
        }

        RandomAccessFile(pkgFile, "r").use { f ->
            val p = PkgFormat.read(f)
            note("source ${p.version} entries=${p.entries.size}")
            for (e in p.entries) {
                check()
                // Also here: the plan may have been made from an earlier state of the file.
                if (PkgFormat.unsafeName(e.name)) throw ConvertException("scene.pkg has an entry with an unsafe name (${printableName(e.name)}). Nothing was written.")
                val lower = e.name.lowercase(Locale.ROOT)
                names += lower
                val ext = PkgFormat.extension(e.name)
                if (ext in AUDIO_EXT && !opts.keepAudio) {
                    dropped++
                    note("drop   ${e.name} (${e.size} B audio)")
                    continue
                }
                var replaced: File? = null
                if (ext == "json" && (lower.startsWith("effects/") || lower.startsWith("materials/")) && e.size < 1_000_000 &&
                    jsonBytes + e.size <= MAX_JSON_CACHE
                ) {
                    // Kept for the heavy-scene check, up to a total: past it the check just sees fewer files.
                    jsonBytes += e.size
                    jsonTexts[lower] = String(readEntry(f, p, e), Charsets.UTF_8)
                }
                when {
                    ext == "tex" -> {
                        val t = parseTex(f, p, e)
                        when (val kind = kindOf(t)) {
                            TexKind.MATERIALIZE, TexKind.BLOCK_COMPRESSED -> {
                                texIndex++
                                listener.progress(ConvertProgress(ConvertProgress.Step.TEXTURE, texIndex, total))
                                val reduce = opts.divisor > 1 && isReducible(e.name)
                                if (opts.divisor > 1 && !reduce) keptNotReducible++
                                val file = spoolFile()
                                val m = try {
                                    // Only decoded textures are loaded; copied ones are streamed from the package.
                                    val src = readEntry(f, p, e)
                                    heap.sample()
                                    val d = if (reduce) opts.divisor else 1
                                    if (kind == TexKind.MATERIALIZE) {
                                        materialize(e.name, src, t, d, opts.lz4, decoder, file, check, heap)
                                    } else {
                                        decodeDxt(e.name, src, t, d, opts.lz4, file, check, heap)
                                    }
                                } catch (oom: OutOfMemoryError) {
                                    file.delete()
                                    throw ConvertException(
                                        "Not enough memory for the texture ${e.name}" + (planned(pl, e.name)?.let { " (${it.width} × ${it.height})" } ?: "") +
                                            ". Try Half or Quarter.",
                                    )
                                }
                                val l = largest
                                if (isReducible(e.name) && (l == null || m.size.longEdge > l.longEdge)) largest = m.size
                                if (kind == TexKind.BLOCK_COMPRESSED) decodedDxt++
                                replaced = file
                                note("CHANGE ${e.name}  ${m.note}")
                            }
                            TexKind.UNSUPPORTED -> {
                                unsupported++
                                note("copy   ${e.name}  (format ${t.format}${if (t.isBlockCompressed) ", DXT data of an unexpected size" else ""}, unchanged)")
                            }
                            TexKind.ANIMATED -> {
                                keptAnimated++
                                note("copy   ${e.name}  (animated, unchanged)")
                            }
                            TexKind.VIDEO -> {
                                keptVideo++
                                note("copy   ${e.name}  (video texture, unchanged)")
                            }
                            TexKind.RAW -> note("copy   ${e.name}")
                        }
                    }
                    (ext == "frag" || ext == "vert") && e.size > ShaderPatcher.MAX_FILE -> {
                        // Not read at all: far larger than any real shader, and the rules would take too long.
                        if (opts.shaderPatch) shadersSkipped++
                        note("copy   ${e.name}  (shader of ${e.size} B, too large to adjust, unchanged)")
                    }
                    ext == "frag" || ext == "vert" -> {
                        val stage = ShaderStage.of(e.name)
                        val src = readEntry(f, p, e)
                        val r = if (opts.shaderPatch) ShaderPatcher.patch(src, stage = stage, check = check) else ShaderPatchResult(src, 0, emptyMap())
                        if (stage == ShaderStage.FRAGMENT) HeavyShader.heavyLoop(String(r.bytes, Charsets.ISO_8859_1), check)?.let { heavy[lower] = it }
                        if (r.skipped != null) {
                            shadersSkipped++
                            note("copy   ${e.name}  (shader not adjusted: ${r.skipped})")
                        } else if (r.changed) {
                            val file = spoolFile()
                            file.writeBytes(r.bytes)
                            replaced = file
                            shadersChanged++
                            note("CHANGE ${e.name}  shader patch: ${r.edits} edit(s); rules: " + r.fired.entries.joinToString { "${it.key} ${it.value}" })
                        } else {
                            note("copy   ${e.name}  (shader, ${if (opts.shaderPatch) "no rule fired" else "not patched"})")
                        }
                    }
                    lower == "scene.json" -> {
                        if (e.size > MAX_JSON_FILE) throw ConvertException("scene.json is too large (${Admission.mb(e.size)}).")
                        val original = readEntry(f, p, e)
                        sceneText = String(original, Charsets.UTF_8)
                        var bytes = original
                        if (opts.bakeUserValues) {
                            val b = UserValues.bake(bytes, projectBytes)
                            if (b.problem != null) {
                                bakeFailed = true
                                note("value  ${e.name}  not written (${b.problem}); the scene keeps its own values")
                            }
                            if (b.changed) {
                                bytes = b.bytes
                                baked += b.changes.size
                                for (c in b.changes) note("value  ${e.name}  $c")
                            }
                        }
                        if (opts.divisor > 1) {
                            bytes = try {
                                SceneJson.addTextureReduction(bytes, opts.divisor)
                            } catch (x: IllegalStateException) {
                                throw ConvertException("scene.json can't take the smaller size (${x.message}). Convert at Original.", x)
                            }
                            note("CHANGE ${e.name}  +texturereduction=${opts.divisor}")
                        }
                        if (bytes !== original) {
                            val file = spoolFile()
                            file.writeBytes(bytes)
                            replaced = file
                            if (opts.divisor == 1) note("CHANGE ${e.name}  user values")
                        }
                    }
                }
                if (replaced == null) {
                    outs += OutEntry(e.name, pkgFile, p.dataStart + e.offset, e.size)
                } else {
                    outs += OutEntry(e.name, replaced, 0, replaced.length())
                }
                heap.sample()
            }
        }

        // project.json and the preview sit beside scene.pkg on the desktop; the mobile package carries them inside.
        val proj = File(dir, PROJECT_JSON)
        if (PROJECT_JSON !in names) {
            outs += OutEntry(PROJECT_JSON, proj, 0, proj.length())
            note("add    $PROJECT_JSON")
        }
        val pj = String(projectBytes, Charsets.UTF_8)
        val prev = PREVIEW.find(pj)?.groupValues?.get(1)
        if (prev != null) {
            val pf = File(dir, prev)
            val plain = '/' !in prev && '\\' !in prev && !prev.contains("..")
            if (plain && pf.isFile && prev.lowercase(Locale.ROOT) !in names) {
                outs += OutEntry(prev, pf, 0, pf.length())
                note("add    $prev")
            }
        }

        // Heavy-scene heuristic: a heavy fragment shader that runs on a full-screen layer.
        var heavyNote = false
        val scene = sceneText
        if (heavy.isNotEmpty() && scene != null) {
            val used = HeavyShader.fullScreenFragments(scene, check) { jsonTexts[it.lowercase(Locale.ROOT)] }.map { it.lowercase(Locale.ROOT) }
            for (name in used) {
                val h = heavy[name] ?: continue
                heavyNote = true
                note("heavy  $name  loop of ${h.iterations} with ${h.samples} texture read(s), ${h.calls} call(s), on a full-screen layer")
            }
        }

        val notes = ArrayList<String>()
        if (dropped > 0) notes += "Sound removed; Wallpaper Engine on Android is silent."
        if (decodedDxt > 0) notes += "${count(decodedDxt, "compressed (DXT) texture")} converted to plain pictures; the phone's graphics can't read DXT."
        if (unsupported > 0) {
            notes += "${count(unsupported, "texture")} in a format this converter doesn't convert copied unchanged; ${if (unsupported == 1) "it" else "they"} may not show on the phone."
        }
        if (keptNotReducible > 0) notes += "${count(keptNotReducible, "texture")} outside the main materials folder kept at full size."
        if (keptAnimated > 0) notes += "${count(keptAnimated, "animated texture")} copied unchanged and not reduced; ${if (keptAnimated == 1) "it" else "they"} may not move on the phone."
        if (keptVideo > 0) notes += "${count(keptVideo, "video texture")} copied unchanged."
        if (shadersChanged > 0) notes += "Adjusted ${count(shadersChanged, "shader")} for the phone's graphics."
        if (shadersSkipped > 0) {
            notes += "${count(shadersSkipped, "shader")} too large to adjust copied unchanged; ${if (shadersSkipped == 1) "it" else "they"} may not work on the phone."
        }
        if (baked > 0) notes += "${count(baked, "option value")} from the wallpaper's settings written into the scene."
        if (bakeFailed) notes += "The wallpaper's settings couldn't be written into the scene; it shows its default values."
        if (heavyNote) notes += HeavyShader.NOTE
        return Entries(outs, notes, log, largest)
    }

    private fun printableName(n: String) = n.take(60).map { if (it < ' ' || it == '\u007f') '?' else it }.joinToString("")

    private fun planned(pl: ScenePlan, name: String): Size? = pl.textures.firstOrNull { it.name == name }?.size

    private fun count(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"

    private class Materialized(val size: Size, val note: String)

    /**
     * Decodes every image of [t] (the base mip only; mobile textures carry one mip) to RGBA8,
     * reduced by [divisor], and writes the materialized texture to [file]. Format as in
     * Converter.materializeTex: header of the last image's pre-reduction size, TEXB0004 with
     * image format -1, one mip per image, then the source's tail.
     */
    private fun materialize(
        name: String,
        src: ByteArray,
        t: TexInfo,
        divisor: Int,
        lz4: Boolean,
        decoder: ImageDecoder,
        file: File,
        check: () -> Unit,
        heap: HeapMeter,
    ): Materialized {
        var hdrW = 0
        var hdrH = 0
        var note = ""
        var last = Size(0, 0)
        FileOutputStream(file).use { fos ->
            val os = BufferedOutputStream(fos, 1 shl 16)
            // The header sizes are patched in at the end (they are the last image's).
            os.write(Tex.materializedHeader(t, 0, 0))
            for (mips in t.images) {
                check()
                val m = mips[0]
                val bytes: ByteArray
                val off: Int
                val len: Int
                if (m.lz4 == 1) {
                    bytes = lz4(name, src, m)
                    off = 0
                    len = bytes.size
                } else {
                    bytes = src
                    off = m.dataOff
                    len = m.dataLen
                }
                val img = try {
                    decoder.decode(bytes, off, len)
                } catch (oom: OutOfMemoryError) {
                    throw oom
                } catch (x: Exception) {
                    throw ConvertException("The image inside $name can't be decoded (${x.message ?: x.javaClass.simpleName}).", x)
                }
                var px: ByteArray
                var w: Int
                var h: Int
                try {
                    heap.sample()
                    var cw = img.width
                    var ch = img.height
                    if (t.imgW > 0 && t.imgH > 0 && t.imgW <= cw && t.imgH <= ch && (t.imgW != cw || t.imgH != ch)) {
                        cw = t.imgW
                        ch = t.imgH
                        note += " cropped"
                    }
                    hdrW = cw
                    hdrH = ch
                    if (divisor > 1) {
                        w = Pixels.reduce(cw, divisor)
                        h = Pixels.reduce(ch, divisor)
                        note += " reduced from ${cw}x$ch"
                        px = Pixels.resizeArea(img, cw, ch, w, h, check)
                    } else {
                        w = cw
                        h = ch
                        px = Pixels.readAll(img, cw, ch, check)
                    }
                } finally {
                    img.close()
                }
                heap.sample()
                writeMip(os, w, h, px, lz4)
                heap.sample()
                last = Size(w, h)
                note = "RGBA8 ${w}x$h$note"
            }
            if (t.tailStart < src.size) os.write(src, t.tailStart, src.size - t.tailStart)
            os.flush()
        }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek((Tex.HEADER_INTS_AT + 8).toLong())
            for (v in intArrayOf(hdrW, hdrH, hdrW, hdrH)) raf.write(Le.bytes(v))
        }
        val from = when (t.imageFormat) {
            Tex.IMAGE_JPEG -> "JPEG"
            Tex.IMAGE_PNG -> "PNG"
            else -> "fmt${t.imageFormat}"
        }
        return Materialized(last, "$from ${t.container} -> TEXB0004 ${note.trim()} hdr ${hdrW}x$hdrH")
    }

    /**
     * A DXT1/3/5 texture to the same raw RGBA8 shape [materialize] writes (Converter2.java
     * dxtToMobileRgba, which worked on the phone): only each image's first mip is decoded, cut to
     * the header's image size (the block data is padded to a multiple of 4), reduced by [divisor];
     * header sizes are the size before reduction. The block rows are decoded as the copy or the
     * reduction reads them ([DxtImage]), so only the output and one 4-row strip are in memory
     * besides the compressed data.
     */
    private fun decodeDxt(
        name: String,
        src: ByteArray,
        t: TexInfo,
        divisor: Int,
        lz4: Boolean,
        file: File,
        check: () -> Unit,
        heap: HeapMeter,
    ): Materialized {
        var hdrW = 0
        var hdrH = 0
        var last = Size(0, 0)
        var reducedFrom = ""
        FileOutputStream(file).use { fos ->
            val os = BufferedOutputStream(fos, 1 shl 16)
            os.write(Tex.materializedHeader(t, 0, 0))
            for (mips in t.images) {
                check()
                val m = mips[0]
                val img = if (m.lz4 == 1) DxtImage(lz4(name, src, m), 0, m.w, m.h, t.format) else DxtImage(src, m.dataOff, m.w, m.h, t.format)
                heap.sample()
                val c = dxtCrop(t, m)
                hdrW = c.width
                hdrH = c.height
                val px: ByteArray
                if (divisor > 1) {
                    last = Pixels.reduce(c, divisor)
                    reducedFrom = " reduced from $c"
                    px = Pixels.resizeArea(img, c.width, c.height, last.width, last.height, check)
                } else {
                    last = c
                    px = Pixels.readAll(img, c.width, c.height, check)
                }
                heap.sample()
                writeMip(os, last.width, last.height, px, lz4)
                heap.sample()
            }
            os.flush()
        }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek((Tex.HEADER_INTS_AT + 8).toLong())
            for (v in intArrayOf(hdrW, hdrH, hdrW, hdrH)) raf.write(Le.bytes(v))
        }
        val first = t.images[0]
        return Materialized(
            last,
            "${Dxt.name(t.format)} ${t.container} ${t.texW}x${t.texH} (${first.size} mips) -> TEXB0004 RGBA8 $last 1 mip$reducedFrom hdr ${hdrW}x$hdrH",
        )
    }

    /** mipCount 1, then the mip record: w, h, isLZ4, decompressedSize, size, data. LZ4 only when it is smaller. */
    private fun writeMip(os: BufferedOutputStream, w: Int, h: Int, raw: ByteArray, lz4: Boolean) {
        os.write(Le.bytes(1))
        if (lz4) {
            val c = Lz4.compress(raw)
            // Self-check: the compressor's output must decode to the input.
            check(Lz4.decodesTo(c.bytes, c.length, raw, raw.size)) { "LZ4 round-trip failed" }
            if (c.length < raw.size) {
                os.write(Tex.mipRecordHeader(w, h, true, raw.size, c.length))
                os.write(c.bytes, 0, c.length)
                return
            }
        }
        os.write(Tex.mipRecordHeader(w, h, false, raw.size, raw.size))
        os.write(raw)
    }
}
