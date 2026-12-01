package io.github.berusella.wesearch.convert

import io.github.berusella.wesearch.data.JsonStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import weworkshop.mpkg.Admission
import weworkshop.mpkg.ConvertCancelledException
import weworkshop.mpkg.ConvertException
import weworkshop.mpkg.ConvertListener
import weworkshop.mpkg.ConvertOptions
import weworkshop.mpkg.ConvertProgress
import weworkshop.mpkg.ImageDecoder
import weworkshop.mpkg.OutputNames
import weworkshop.mpkg.Quality
import weworkshop.mpkg.SceneConverter
import weworkshop.mpkg.ScenePlan
import java.io.File
import java.util.Locale

/** What converted.json keeps about one finished conversion (the file itself is found on disk). */
@Serializable
data class ConvertRecord(
    val id: Long,
    /** The file name in the output folder. */
    val file: String,
    /** The quality chosen ("auto", "half", ...). */
    val quality: String,
    /** What it meant: 1, 2 or 4. */
    val divisor: Int,
    val bytes: Long,
    val notes: List<String> = emptyList(),
    val at: Long,
    /** [SceneConverter.REVISION] of the converter that made the file; records from 0.9 have none (1). */
    val revision: Int = 1,
)

@Serializable
data class ConvertFailure(val id: Long, val reason: String, val at: Long)

/**
 * converted.json in the app's files folder: a sidecar, so nothing is written into the user's
 * folders except the .mpkg itself. Lost on uninstall; the files are still recognised by name.
 */
@Serializable
data class ConvertFile(val v: Int = 1, val records: List<ConvertRecord> = emptyList(), val failures: List<ConvertFailure> = emptyList())

/** A conversion asked for: [auto] when it follows a download by itself. */
data class ConvertRequest(val id: Long, val title: String, val quality: Quality, val auto: Boolean = false)

data class ConvertRunning(val request: ConvertRequest, val progress: ConvertProgress, val cancelling: Boolean = false)

/** Everything the screens show about conversions. */
data class ConversionsState(
    val running: ConvertRunning? = null,
    val queued: List<ConvertRequest> = emptyList(),
    val records: Map<Long, ConvertRecord> = emptyMap(),
    val failures: Map<Long, ConvertFailure> = emptyMap(),
) {
    val busy: Boolean get() = running != null || queued.isNotEmpty()
}

/** Where things go and what the phone offers; faked in JVM tests. */
interface ConvertEnv {
    /** `Download/WE-Mpkg`. */
    fun outDir(): File

    /** `<download folder>/<id>`, or null when that isn't a plain item folder. */
    fun itemDir(id: Long): File?

    /** Scratch space for spooled entries (in the app's cache). */
    fun workDir(): File

    val decoder: ImageDecoder

    /** The screen's long edge in pixels (Auto quality). */
    fun screenLongEdge(): Int

    /** Usable bytes on the volume of [dir], or null when unknown. */
    fun freeBytes(dir: File): Long? = try {
        // usableSpace is 0 both for a full disk and for a path that doesn't exist: only the second is "unknown".
        if (dir.exists()) dir.usableSpace else null
    } catch (_: Exception) {
        null
    }

    /** How much more the Java heap may grow. */
    fun availableHeap(): Long {
        val r = Runtime.getRuntime()
        return r.maxMemory() - (r.totalMemory() - r.freeMemory())
    }

    /** Tells other apps (the Wallpaper Engine file picker) about a new file. */
    fun mediaScan(file: File) {}
}

/** What a tap on "Convert for phone" led to. */
enum class ConvertStart { QUEUED, ALREADY }

/**
 * Scene conversions, one at a time, in the app's process scope (they go on when the screen is
 * left; the foreground notification shows them like downloads). State lives in [state] and,
 * for finished and failed ones, in converted.json.
 *
 * Safety: the package is written to a `.part` file and renamed only when complete, so a killed
 * process never leaves a broken `.mpkg`; stale `.part` files and spool files are removed in
 * [load]. A new file for an item replaces the old one only after it is complete. The item's
 * download folder is only read.
 */
class SceneConversions(
    private val scope: CoroutineScope,
    private val store: JsonStore<ConvertFile>?,
    private val env: ConvertEnv,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    /** Output files changed: the library rescans. */
    private val onChanged: () -> Unit = {},
    /** True while a conversion runs (wake lock). */
    private val onRunningChanged: (Boolean) -> Unit = {},
) {
    private val appLog: (String) -> Unit get() = log

    private val _state = MutableStateFlow(ConversionsState())
    val state: StateFlow<ConversionsState> = _state.asStateFlow()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()

    init {
        scope.launch {
            for (w in wake) {
                while (true) {
                    val next = synchronized(lock) {
                        val s = _state.value
                        if (s.running != null || s.queued.isEmpty()) return@synchronized null
                        val r = s.queued.first()
                        _state.value = s.copy(queued = s.queued.drop(1), running = ConvertRunning(r, ConvertProgress(ConvertProgress.Step.READING)))
                        r
                    } ?: break
                    onRunningChanged(true)
                    try {
                        run(next)
                    } catch (t: Throwable) {
                        // Never let one conversion end the worker (a StackOverflowError, an
                        // unexpected Error): it is recorded as failed and the next one runs.
                        if (t is CancellationException) throw t
                        fail(next.id, "Conversion failed (${t.javaClass.simpleName}).")
                    } finally {
                        // Under the lock: start() and cancel() read and write the state under it, and a
                        // copy they made before this would put the finished run back (B-L2).
                        synchronized(lock) { _state.update { it.copy(running = null) } }
                        onRunningChanged(false)
                        onChanged()
                    }
                }
            }
        }
    }

    /** Reads converted.json and removes leftovers of an interrupted run. Call once, off the main thread. */
    fun load() {
        val saved = try {
            store?.read()
        } catch (e: Exception) {
            null
        } ?: ConvertFile()
        _state.update { s ->
            s.copy(
                records = saved.records.filter { it.id > 0 }.associateBy { it.id },
                failures = saved.failures.filter { it.id > 0 }.associateBy { it.id },
            )
        }
        cleanLeftovers()
    }

    private fun cleanLeftovers() {
        try {
            val parts = env.outDir().listFiles { f -> f.isFile && OutputNames.isPart(f.name) }.orEmpty()
            for (p in parts) p.delete()
            if (parts.isNotEmpty()) log("Converter: removed ${parts.size} unfinished .part file(s)")
        } catch (_: Exception) {
            // no access to the folder yet; the next start tries again
        }
        try {
            env.workDir().deleteRecursively()
        } catch (_: Exception) {
            // best effort
        }
    }

    /** Queues a conversion of [id]. A second request for the same item while one is queued or running is ignored. */
    fun start(req: ConvertRequest): ConvertStart {
        synchronized(lock) {
            val s = _state.value
            if (s.running?.request?.id == req.id || s.queued.any { it.id == req.id }) return ConvertStart.ALREADY
            // update {}, not a copy of the value read above: progress updates run outside the lock (B-L2).
            _state.update { it.copy(queued = it.queued + req, failures = it.failures - req.id) }
        }
        log("Converter: queued ${req.id} at ${req.quality.label}" + if (req.auto) " (after its download)" else "")
        wake.trySend(Unit)
        return ConvertStart.QUEUED
    }

    /** Cancels a queued or running conversion of [id]; the running one stops at its next check. */
    fun cancel(id: Long) {
        synchronized(lock) {
            _state.update { s ->
                val running = s.running
                s.copy(
                    queued = s.queued.filter { it.id != id },
                    running = if (running != null && running.request.id == id) running.copy(cancelling = true) else running,
                )
            }
        }
        log("Converter: cancel $id")
    }

    fun cancelAll() {
        val s = _state.value
        (s.queued.map { it.id } + listOfNotNull(s.running?.request?.id)).forEach(::cancel)
    }

    /**
     * Deletes the converted file of [id] (only a file named for that id directly in the output
     * folder) and its record. Refused while that item converts.
     */
    fun deleteOutput(id: Long): Boolean {
        if (_state.value.running?.request?.id == id) return false
        var ok = true
        for (f in outputsOf(id)) if (!f.delete()) ok = false
        synchronized(lock) { _state.update { it.copy(records = it.records - id, failures = it.failures - id) } }
        save()
        log("Converter: deleted the converted file of $id" + if (ok) "" else " (some files could not be deleted)")
        onChanged()
        return ok
    }

    private fun outputsOf(id: Long): List<File> =
        env.outDir().listFiles { f -> f.isFile && OutputNames.idOf(f.name) == id }.orEmpty().toList()

    /** Reads the scene's plan for the quality sheet (sizes per choice). Off the main thread. */
    fun plan(id: Long): Result<ScenePlan> = try {
        val dir = env.itemDir(id) ?: throw ConvertException("The item folder is missing.")
        Result.success(SceneConverter.plan(dir, env.decoder))
    } catch (e: ConvertException) {
        Result.failure(e)
    } catch (e: OutOfMemoryError) {
        // The quality sheet calls this from a LaunchedEffect: an Error escaping here would end the app (C-M4).
        Result.failure(ConvertException("Not enough memory to read this scene."))
    } catch (e: Throwable) {
        Result.failure(ConvertException("The scene can't be read (${e.javaClass.simpleName})."))
    }

    private fun cancelled(id: Long): Boolean = _state.value.running?.let { it.request.id == id && it.cancelling } ?: true

    private fun run(req: ConvertRequest) {
        val id = req.id
        val t0 = clock()
        try {
            val dir = env.itemDir(id) ?: throw ConvertException("The item folder is missing.")
            if (!File(dir, SceneConverter.SCENE_PKG).isFile) throw ConvertException("scene.pkg is missing in ${dir.path}. Check the download.")
            val check = { if (cancelled(id)) throw ConvertCancelledException() }
            val plan = SceneConverter.plan(dir, env.decoder, check)
            val divisor = Quality.divisorFor(req.quality, plan.largestColour, env.screenLongEdge())
            val outDir = env.outDir()
            if (!outDir.isDirectory && !outDir.mkdirs()) throw ConvertException("Can't create ${outDir.path}. Allow All files access, then try again.")
            if (!outDir.canWrite()) throw ConvertException("Can't write to ${outDir.path}. Allow All files access, then try again.")
            val opts = ConvertOptions(divisor = divisor, lz4 = true)
            val extra = File(dir, SceneConverter.PROJECT_JSON).length() + 2_000_000
            val need = Admission.need(plan, divisor, opts.lz4, opts.decodedOnHeap, extra)
            val free = listOfNotNull(env.freeBytes(outDir), env.freeBytes(env.workDir().parentFile ?: outDir)).minOrNull()
            // The heap still holds garbage from an earlier conversion: when it looks short, collect once and look again.
            if (Admission.problem(need, env.availableHeap(), free, divisor) != null) System.gc()
            Admission.problem(need, env.availableHeap(), free, divisor)?.let { throw ConvertException(it) }
            log(
                "Converter: $id at ${req.quality.label} (divisor $divisor); ${plan.toMaterialize} texture(s), largest ${plan.largestColour ?: "none"}; " +
                    "needs about ${Admission.mb(need.heapBytes)} heap of ${Admission.mb(env.availableHeap())} free",
            )
            val out = File(outDir, OutputNames.fileName(id, req.title))
            val r = SceneConverter.convert(
                dir, out, env.workDir(), opts, env.decoder,
                object : ConvertListener {
                    override fun progress(p: ConvertProgress) {
                        _state.update { s -> s.copy(running = s.running?.takeIf { it.request.id == id }?.copy(progress = p) ?: s.running) }
                    }

                    override fun isCancelled() = cancelled(id)

                    override fun log(line: String) {
                        // (the class's log, not this listener's own: no recursion)
                        if (!line.startsWith("copy")) appLog("Converter: $id $line")
                    }
                },
                plan,
            )
            // The new file is complete: older ones for this item (another title or name) go.
            for (f in outputsOf(id)) if (f.name != out.name) f.delete()
            val rec = ConvertRecord(id, out.name, req.quality.wire, divisor, r.bytes, r.notes, clock(), SceneConverter.REVISION)
            synchronized(lock) { _state.update { it.copy(records = it.records + (id to rec), failures = it.failures - id) } }
            save()
            try {
                env.mediaScan(out)
            } catch (_: Exception) {
                // other apps see the file a little later
            }
            val rt = Runtime.getRuntime()
            log(
                String.format(
                    Locale.US, "Converter: %d done in %.1f s, %s, %s; peak heap %d MB of %d MB",
                    id, (clock() - t0) / 1000.0, out.name, Admission.mb(r.bytes), r.peakHeapBytes / 1_048_576, rt.maxMemory() / 1_048_576,
                ),
            )
            for (n in r.notes) log("Converter: note: $n")
        } catch (e: ConvertCancelledException) {
            log("Converter: $id cancelled")
        } catch (e: CancellationException) {
            log("Converter: $id stopped")
        } catch (e: ConvertException) {
            fail(id, e.message ?: "Conversion failed.")
        } catch (e: OutOfMemoryError) {
            fail(id, "Not enough memory to convert this scene. Try Half or Quarter, or close other apps.")
        } catch (e: Exception) {
            fail(id, "Conversion failed (${e.javaClass.simpleName}${e.message?.let { ": ${it.take(160)}" } ?: ""}).")
        }
    }

    private fun fail(id: Long, reason: String) {
        log("Converter: $id FAILED: $reason")
        synchronized(lock) { _state.update { it.copy(failures = it.failures + (id to ConvertFailure(id, reason, clock()))) } }
        save()
    }

    private val saveLock = Any()

    private fun save() {
        val s = store ?: return
        // State read and file written under one lock: two saves can't land in the wrong order.
        synchronized(saveLock) {
            val v = _state.value
            try {
                s.write(ConvertFile(records = v.records.values.sortedBy { it.id }, failures = v.failures.values.sortedBy { it.id }))
            } catch (e: Exception) {
                log("Could not save converted.json (${e.javaClass.simpleName})")
            }
        }
    }
}
