package weworkshop.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import `in`.dragonbra.javasteam.depotdownloader.data.PubFileItem
import `in`.dragonbra.javasteam.enums.EWorkshopFileType
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.util.log.LogListener
import `in`.dragonbra.javasteam.util.log.LogManager
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads one Workshop item with JavaSteam's DepotDownloader port.
 *
 * DepotDownloader 1.8.0 has a few ways to fail silently, which this class guards against
 * (see JavaSteam javasteam-depotdownloader/.../DepotDownloader.kt):
 *  - a depot the account can't access is skipped with only a log line, and the download
 *    then "completes" with zero files -> we count files on disk and, if no depot
 *    completed, report the logged error as the failure;
 *  - an item that throws fires onDownloadFailed but never completes getCompletion()
 *    -> we wait on our own future fed by both;
 *  - a chunk that fails to download/decompress is dropped and the downloader waits for it
 *    forever -> we stop after [stallTimeoutSec] without any progress;
 *  - ordinary Workshop items (file type 0) are skipped as "unsupported file type First"
 *    -> see [allowWorkshopFileTypeZero];
 *  - bookkeeping in `.DepotDownloader/` it can't read (another tool's, or its own cut off by a
 *    crash) fails every download into that folder -> see [DownloadBookkeeping];
 *  - a chunk whose write fails is only logged, the depot still "completes" and is recorded
 *    as installed, and the next run trusts the pre-allocated file -> [DownloadCompleteness]
 *    checks sizes, and chunk checksums when an error was logged or nothing was written.
 *
 * Never throws (except for cancellation of the calling thread): every failure becomes one of
 * the [Result.Failure] kinds with a one-line [Result.Failure.detail], and the exception goes
 * to [onError] for the log. Which kind a JavaSteam message means is decided in one place,
 * [DownloadFailures], so callers never read the wording.
 */
class WorkshopDownloader(
    private val session: SteamSession,
    private val out: (String) -> Unit,
    private val onError: (String, Throwable) -> Unit = { msg, e -> out("$msg\n${e.stackTraceToString()}") },
) {
    /** How a download ended: [Done], or one of a closed set of failure kinds. */
    sealed interface Result {
        /** Every file is on disk and passed the completeness check. */
        data class Done(val files: Int, val bytes: Long) : Result

        /** The download did not finish; [detail] is one plain line for the log and the job's message. */
        sealed interface Failure : Result {
            val detail: String
        }

        /** Nothing arrived for [idleSec] seconds; [lastError] is the first error JavaSteam logged, if any. */
        data class Stalled(val idleSec: Long, val lastError: String?) : Failure {
            override val detail: String get() = "no progress for ${idleSec}s" + (lastError?.let { " (last error: $it)" } ?: "")
        }

        /** Steam refuses this account the item or its depot. */
        data class NoAccess(override val detail: String) : Failure

        /** Steam has no downloadable content for the item (no manifest, no such file). */
        data class NotFound(override val detail: String) : Failure

        /** The caller's cancel check turned true. */
        data object Cancelled : Failure {
            override val detail: String get() = "cancelled"
        }

        /** Anything else: local file errors, incomplete downloads, other Steam errors. */
        data class Failed(override val detail: String) : Failure
    }

    fun download(
        appId: Int,
        pubFileId: Long,
        outputDir: File,
        licenses: List<License>,
        stallTimeoutSec: Long = 120,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {},
    ): Result {
        try {
            outputDir.mkdirs()
            DownloadBookkeeping.prepare(outputDir)?.let(out)
        } catch (e: Exception) {
            onError("Checking the download bookkeeping failed", e)
            return DownloadFailures.of(e)
        }
        var retried = false
        while (true) {
            try {
                return downloadOnce(appId, pubFileId, outputDir, licenses, stallTimeoutSec, isCancelled, onProgress)
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Throwable) {
                if (e is java.util.concurrent.CancellationException && isCancelled()) return Result.Cancelled
                onError("The download failed", e)
                if (!retried && DownloadBookkeeping.isBookkeepingError(e)) {
                    retried = true
                    out(DownloadBookkeeping.moveAside(outputDir, "reading it failed (${e.javaClass.simpleName})"))
                    out("Trying the download once more")
                    continue
                }
                return DownloadFailures.of(e)
            }
        }
    }

    /** One try; failures inside DepotDownloader come back as exceptions. */
    private fun downloadOnce(
        appId: Int,
        pubFileId: Long,
        outputDir: File,
        licenses: List<License>,
        stallTimeoutSec: Long = 120,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {},
    ): Result {
        val done = CompletableFuture<Unit>()
        val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
        // Listener methods run on DepotDownloader's IO threads, hence atomics.
        val lastProgress = AtomicLong(System.nanoTime())
        val filesReported = AtomicInteger(0)
        val depotsCompleted = AtomicInteger(0)
        val lastChunkLine = AtomicLong(0)

        // DepotDownloader reports per-depot problems only through JavaSteam's logger (and only
        // when constructed with debug = true). Collect its error lines; debug lines are ignored.
        val errorCollector = object : LogListener {
            override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) {}
            override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) {
                if (clazz.name.startsWith("in.dragonbra.javasteam.depotdownloader")) {
                    errors += listOfNotNull(message, throwable?.let { "${it.javaClass.simpleName}: ${it.message}" })
                        .joinToString(" / ")
                }
            }
        }

        val listener = object : IDownloadListener {
            private fun tick() = lastProgress.set(System.nanoTime())
            override fun onDownloadStarted(item: DownloadItem) { tick(); out("download started") }
            override fun onStatusUpdate(message: String) { tick(); out("status: $message") }
            override fun onFileCompleted(depotId: Int, fileName: String, depotPercentComplete: Float) {
                tick()
                filesReported.incrementAndGet()
                onProgress(depotPercentComplete)
                out("file  %5.1f%%  %s".format(depotPercentComplete * 100, File(fileName).relativeToOrSelf(outputDir)))
            }
            override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) {
                tick()
                onProgress(depotPercentComplete)
                val now = System.currentTimeMillis()
                val last = lastChunkLine.get()
                if (now - last >= 2000 && lastChunkLine.compareAndSet(last, now)) { // max one line per 2 s
                    out("chunk %5.1f%%  %.1f MB".format(depotPercentComplete * 100, uncompressedBytes / 1048576.0))
                }
            }
            override fun onDepotCompleted(depotId: Int, compressedBytes: Long, uncompressedBytes: Long) {
                tick()
                depotsCompleted.incrementAndGet()
                out("depot $depotId done: $uncompressedBytes bytes ($compressedBytes compressed)")
            }
            override fun onDownloadCompleted(item: DownloadItem) { done.complete(Unit) }
            override fun onDownloadFailed(item: DownloadItem, error: Throwable) { done.completeExceptionally(error) }
        }

        allowWorkshopFileTypeZero()
        outputDir.mkdirs()
        LogManager.addListener(errorCollector)
        // Phone-friendly limits: fewer parallel 1 MB chunk buffers than the default 8/8.
        val dd = DepotDownloader(session.client, licenses, debug = true, maxDownloads = 4, maxDecompress = 2)
        try {
            dd.addListener(listener)
            dd.getCompletion().whenComplete { _, e -> if (e == null) done.complete(Unit) else done.completeExceptionally(e) }
            dd.add(PubFileItem(appId = appId, pubFile = pubFileId, installDirectory = outputDir.absolutePath))
            dd.finishAdding()

            while (true) {
                try {
                    done.get(1, TimeUnit.SECONDS)
                    break
                } catch (_: TimeoutException) {
                    if (isCancelled()) return Result.Cancelled
                    val idle = (System.nanoTime() - lastProgress.get()) / 1_000_000_000
                    if (idle >= stallTimeoutSec) return Result.Stalled(idle, errors.firstOrNull())
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw e.cause ?: e
                }
            }
            Thread.sleep(300) // listener calls are dispatched asynchronously; let the last ones land
        } finally {
            dd.close()
            LogManager.removeListener(errorCollector)
        }

        val files = contentFiles(outputDir)
        val bytes = files.sumOf { it.length() }
        // Retried CDN errors are logged too, so errors alone don't mean failure. But with no
        // completed depot, an error means the item was skipped (e.g. no access to the depot).
        return when {
            files.isEmpty() -> errors.firstOrNull()?.let(DownloadFailures::fromSteamText) ?: Result.Failed("nothing was downloaded")
            depotsCompleted.get() == 0 && errors.isNotEmpty() -> DownloadFailures.fromSteamText(errors.first())
            else -> {
                if (errors.isNotEmpty()) out("note: ${errors.size} error(s) were logged during the download")
                if (filesReported.get() == 0) out("note: no files were written in this run (already up to date?)")
                confirmComplete(outputDir, files.size, bytes, errors.isNotEmpty() || filesReported.get() == 0, isCancelled)
            }
        }
    }

    /**
     * The partial-download check: DepotDownloader's "completed" is not trusted alone (see
     * [DownloadCompleteness]). Sizes are always checked; chunk checksums too when an error was
     * logged (a dropped chunk write) or nothing was written (files trusted from the record).
     * When the folder is not complete, the bookkeeping is moved aside so the next run checks
     * every file and fetches what is missing.
     */
    private fun confirmComplete(outputDir: File, files: Int, bytes: Long, checksums: Boolean, isCancelled: () -> Boolean): Result {
        if (checksums) out("checking the files against Steam's checksums")
        val outcome = try {
            DownloadCompleteness.check(outputDir, checksums, isCancelled)
        } catch (e: Exception) {
            onError("Checking the finished download failed", e)
            return Result.Failed("the finished download could not be checked (${describeFailure(e)})")
        }
        return when (outcome) {
            is DownloadCompleteness.Outcome.Complete -> {
                out("check: ${outcome.files} files complete${if (outcome.checksums) ", checksums match" else ""}")
                Result.Done(files, bytes)
            }
            DownloadCompleteness.Outcome.Cancelled -> Result.Cancelled
            is DownloadCompleteness.Outcome.Incomplete -> {
                out("check: ${outcome.why}")
                out(DownloadBookkeeping.moveAside(outputDir, "the download it records is not complete"))
                Result.Failed("the download is not complete: ${outcome.why}")
            }
        }
    }

    companion object {
        /**
         * What is actually on disk, without hidden entries at the top: DepotDownloader's state
         * in .DepotDownloader/, its backup, and other tools' marker files such as .we-browser.json.
         */
        fun contentFiles(dir: File): List<File> = dir.walkTopDown()
            .onEnter { it == dir || !(it.parentFile == dir && it.name.startsWith(".")) }
            .filter { it.isFile && !(it.parentFile == dir && it.name.startsWith(".")) }
            .toList()

        /** One plain line for a failed download. */
        fun describeFailure(e: Throwable): String = when {
            DownloadBookkeeping.isBookkeepingError(e) ->
                "the download bookkeeping in ${DepotDownloader.CONFIG_DIR}/ could not be read (${e.javaClass.simpleName})"
            e is OutOfMemoryError -> "the app ran out of memory"
            e is java.io.IOException || e.javaClass.name.startsWith("okio.") ->
                "a file could not be read or written: ${e.message ?: e.javaClass.simpleName}"
            else -> "${e.javaClass.simpleName}: ${e.message}"
        }

        /**
         * Works around a JavaSteam 1.8.0 bug (still on master as of Dec 2025): in
         * EWorkshopFileType both First and Community have the value 0, and
         * EWorkshopFileType.from(0) returns First. DepotDownloader's private
         * SupportedWorkshopFileTypes set lists Community but not First, so it skips every
         * normal Workshop item with "has unsupported file type First" and then never
         * completes. Adding First to that set fixes it. The set is a Kotlin setOf(), which
         * is a mutable LinkedHashSet underneath.
         */
        @Synchronized
        fun allowWorkshopFileTypeZero(): Boolean = try {
            val field = DepotDownloader::class.java.getDeclaredField("SupportedWorkshopFileTypes")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val types = field.get(null) as MutableSet<EWorkshopFileType>
            types.add(EWorkshopFileType.First)
            true
        } catch (e: Exception) {
            // If a JavaSteam update renames the field, fail loudly instead of hanging later.
            throw IllegalStateException("cannot apply the Workshop file type workaround (JavaSteam changed?): $e", e)
        }
    }
}
