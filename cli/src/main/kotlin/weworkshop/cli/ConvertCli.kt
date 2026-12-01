package weworkshop.cli

import weworkshop.mpkg.Admission
import weworkshop.mpkg.ConvertCancelledException
import weworkshop.mpkg.ConvertException
import weworkshop.mpkg.ConvertListener
import weworkshop.mpkg.ConvertOptions
import weworkshop.mpkg.ConvertProgress
import weworkshop.mpkg.Quality
import weworkshop.mpkg.SceneConverter
import java.io.File
import java.nio.file.Files

/**
 * `convert DIR OUT [options]`: the app's Scene -> .mpkg converter on the command line, with
 * ImageIO as the image decoder. Prints what changed, the notes, and a DONE line with the time and
 * the peak heap. Exit 0 ok, 1 failed, 2 bad arguments.
 */
object ConvertCli {
    fun run(argv: List<String>): Int {
        val args = argv.toMutableList()
        fun opt(name: String): String? {
            val i = args.indexOf(name)
            if (i < 0) return null
            val v = args.getOrNull(i + 1) ?: throw IllegalArgumentException("$name needs a value")
            args.removeAt(i); args.removeAt(i)
            return v
        }
        fun flag(name: String) = args.remove(name)
        return try {
            val reduction = opt("--reduction")?.toIntOrNull()
            val qualityText = opt("--quality")
            val screen = opt("--screen")?.toIntOrNull() ?: 2280
            val work = opt("--work")?.let { File(it) }
            val noLz4 = flag("--no-lz4")
            val noShader = flag("--no-shader-patch")
            val keepAudio = flag("--keep-audio")
            val noBake = flag("--no-bake")
            if (args.size != 2 || args.any { it.startsWith("--") }) return usage("convert needs DIR and OUT (and only known options)")
            if (reduction != null && reduction !in setOf(1, 2, 4)) return usage("--reduction must be 1, 2 or 4")
            if (reduction != null && qualityText != null) return usage("use --reduction or --quality, not both")
            val quality = qualityText?.let { q -> Quality.entries.firstOrNull { it.wire == q } ?: return usage("--quality must be auto, original, half or quarter") }
            val dir = File(args[0])
            val outFile = File(args[1])
            if (!File(dir, "scene.pkg").isFile) return usage("${dir.path} holds no scene.pkg")
            if (!outFile.name.endsWith(".mpkg")) return usage("OUT should end in .mpkg")
            convert(dir, outFile, reduction, quality, screen, work, noLz4, noShader, keepAudio, noBake)
        } catch (e: IllegalArgumentException) {
            usage(e.message ?: "bad arguments")
        }
    }

    /** The conversion itself: every failure from here on is "failed" (exit 1), never a usage error or a stack trace. */
    private fun convert(
        dir: File,
        outFile: File,
        reduction: Int?,
        quality: Quality?,
        screen: Int,
        work: File?,
        noLz4: Boolean,
        noShader: Boolean,
        keepAudio: Boolean,
        noBake: Boolean,
    ): Int {
        return try {
            val decoder = ImageIoDecoder()
            val t0 = System.nanoTime()
            val plan = SceneConverter.plan(dir, decoder)
            val divisor = reduction ?: quality?.let { Quality.divisorFor(it, plan.largestColour, screen) } ?: 1
            out("converter revision ${SceneConverter.REVISION}")
            out("scene ${plan.pkgVersion}, ${plan.entries} entries, ${plan.toMaterialize} texture(s) to convert, largest ${plan.largestColour ?: "none"}" +
                (quality?.let { "; ${it.label} -> divisor $divisor" } ?: ""))
            val opts = ConvertOptions(divisor = divisor, lz4 = !noLz4, shaderPatch = !noShader, keepAudio = keepAudio, bakeUserValues = !noBake, decodedOnHeap = true)
            val rt = Runtime.getRuntime()
            val need = Admission.need(plan, divisor, opts.lz4, opts.decodedOnHeap)
            Admission.problem(need, rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()), outFile.absoluteFile.parentFile?.usableSpace, divisor)?.let {
                err("refused: $it")
                return 1
            }
            val scratch = work ?: Files.createTempDirectory("mpkgwork").toFile()
            val r = SceneConverter.convert(dir, outFile, scratch, opts, decoder, object : ConvertListener {
                override fun progress(p: ConvertProgress) {
                    if (p.step == ConvertProgress.Step.TEXTURE) out("  converting ${p.text}")
                }

                override fun log(line: String) = out("  $line")
            }, plan)
            for (n in r.notes) out("note: $n")
            val ms = (System.nanoTime() - t0) / 1_000_000
            out(String.format("DONE %s bytes=%d divisor=%d time=%dms peakHeapUsed=%.1fMB maxHeap=%.0fMB", outFile.name, r.bytes, r.divisor, ms, r.peakHeapBytes / 1048576.0, rt.maxMemory() / 1048576.0))
            0
        } catch (e: ConvertException) {
            err("failed: ${e.message}")
            1
        } catch (e: ConvertCancelledException) {
            err("cancelled")
            1
        } catch (e: OutOfMemoryError) {
            err("failed: not enough memory (try a larger -Xmx or --reduction 2)")
            1
        } catch (e: Exception) {
            err("failed: ${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""}")
            1
        }
    }

    private fun usage(msg: String): Int {
        err("error: $msg")
        err("usage: java -jar we-spike.jar convert DIR OUT [--reduction 1|2|4 | --quality auto|original|half|quarter [--screen PX]] [--no-lz4] [--no-shader-patch] [--no-bake] [--keep-audio] [--work DIR]")
        return 2
    }
}
