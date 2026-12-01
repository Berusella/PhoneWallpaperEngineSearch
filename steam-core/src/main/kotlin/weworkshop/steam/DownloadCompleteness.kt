package weworkshop.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotConfigStore
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.Util
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.FileData
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Checks, without Steam, that a download DepotDownloader reported as finished is really on disk.
 *
 * Why (JavaSteam javasteam-depotdownloader 1.8.0, DepotDownloader.kt):
 *  - Files are pre-allocated at full size before any chunk arrives, so "the file exists" and
 *    "it has the right size" say nothing about its content.
 *  - A chunk whose write fails (createChunkProcessingFlow: "Error writing file") is only
 *    logged; the depot still completes and depot.config records its manifest as installed.
 *  - On the next run into the same folder, a file whose manifest entry is unchanged is
 *    trusted without reading it (downloadSteam3DepotFile: hashMatches and not verifyAll),
 *    so such a hole would never be repaired, and the run writes no file at all.
 *
 * [check] reads the depot(s) depot.config says are installed, loads the cached manifest
 * with JavaSteam's own code (checksum-checked, as DepotDownloader does), and checks that every
 * file is there with the manifest's size. With [check]'s `checksums` it also compares every
 * chunk with the manifest's Adler-32 (JavaSteam's Util.validateSteam3FileChecksums), which
 * reads the whole download once.
 */
object DownloadCompleteness {
    sealed interface Outcome {
        data class Complete(val files: Int, val checksums: Boolean) : Outcome
        data class Incomplete(val why: String) : Outcome
        data object Cancelled : Outcome
    }

    fun check(dir: File, checksums: Boolean, isCancelled: () -> Boolean = { false }): Outcome {
        val configDir = File(dir, DepotDownloader.CONFIG_DIR)
        val depotConfig = File(configDir, "depot.config")
        if (!depotConfig.isFile) return Outcome.Incomplete("the downloader did not record a finished depot")
        DepotConfigStore.loadFromFile(depotConfig.toOkioPath())
        val installed = DepotConfigStore.getInstance().installedManifestIDs
            .filterValues { it != DepotDownloader.INVALID_MANIFEST_ID }
        if (installed.isEmpty()) return Outcome.Incomplete("the downloader did not record a finished depot")
        val files = mutableListOf<FileData>()
        for ((depot, manifest) in installed) {
            val m = Util.loadManifestFromFile(configDir.toOkioPath(), depot, manifest, false)
                ?: return Outcome.Incomplete("the file list of depot $depot is missing")
            files += m.files
        }
        return verifyFiles(dir, files, checksums, isCancelled)
    }

    /** The part of [check] after the manifest is loaded; separate so tests can build [FileData] directly. */
    fun verifyFiles(dir: File, files: List<FileData>, checksums: Boolean, isCancelled: () -> Boolean = { false }): Outcome {
        var count = 0
        var bad = 0
        var firstBad: String? = null
        for (f in files) {
            if (f.flags.contains(EDepotFileFlag.Directory)) continue
            if (isCancelled()) return Outcome.Cancelled
            count++
            val onDisk = File(dir, f.fileName)
            val problem = when {
                !onDisk.isFile -> "missing"
                onDisk.length() != f.totalSize -> "${onDisk.length()} of ${f.totalSize} bytes"
                checksums && !chunksMatch(onDisk, f, isCancelled) -> "content differs from Steam's checksums"
                else -> null
            }
            if (isCancelled()) return Outcome.Cancelled
            if (problem != null) {
                bad++
                if (firstBad == null) firstBad = "${f.fileName}: $problem"
            }
        }
        if (bad > 0) {
            val more = if (bad > 1) " and ${bad - 1} more" else ""
            return Outcome.Incomplete("$bad of $count files are not complete ($firstBad$more)")
        }
        return Outcome.Complete(count, checksums)
    }

    private fun chunksMatch(file: File, f: FileData, isCancelled: () -> Boolean): Boolean =
        FileSystem.SYSTEM.openReadOnly(file.toOkioPath()).use { handle ->
            f.chunks.sortedBy { it.offset }.all { chunk ->
                isCancelled() || Util.validateSteam3FileChecksums(handle, listOf(chunk)).isEmpty()
            }
        }
}
