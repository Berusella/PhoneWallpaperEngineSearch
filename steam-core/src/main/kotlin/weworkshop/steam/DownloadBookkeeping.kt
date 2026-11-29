package weworkshop.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotConfigStore
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.types.DepotManifest
import okio.Path.Companion.toOkioPath
import java.io.File
import java.security.MessageDigest

/**
 * Checks the `.DepotDownloader/` folder JavaSteam's DepotDownloader keeps inside a download
 * folder, before a download starts.
 *
 * JavaSteam 1.8.0 keeps three kinds of files there (javasteam-depotdownloader
 * DepotConfigStore.kt and Util.kt):
 *  - `depot.config`: installed manifest per depot, as JSON (kotlinx.serialization). It is
 *    parsed with no fallback (DepotDownloader.downloadApp -> DepotConfigStore.loadFromFile), so
 *    anything that isn't that JSON fails every download into the folder.
 *  - `<depot>_<manifest>.manifest` + `.manifest.sha`: a cached manifest and its SHA-1. A
 *    missing or mismatched `.sha` just means "download the manifest again".
 *  - `staging/`: scratch space for files being patched.
 *
 * The .NET DepotDownloader uses the same folder and file names, but writes `depot.config` as
 * deflate-compressed protobuf. JavaSteam's own `depot.config` can also be left empty or cut
 * off: it is rewritten in place (not atomically) before and after every depot.
 *
 * When `depot.config` can't be read the JavaSteam way, or a cached manifest whose checksum
 * matches can't be parsed, the whole folder is moved to [BACKUP_DIR] (replacing an older
 * backup) and the download starts without bookkeeping. The content files stay. Without
 * bookkeeping, DepotDownloader checks every existing file against the manifest's chunk
 * checksums and downloads only chunks that are missing or different (DepotDownloader.kt,
 * "No old manifest or file not in old manifest. We must validate.").
 *
 * Moving instead of deleting keeps the other tool's files in case they are wanted later.
 */
object DownloadBookkeeping {
    const val BACKUP_DIR = DepotDownloader.CONFIG_DIR + ".old"

    sealed interface Check {
        /** No `.DepotDownloader/` folder or nothing in it to worry about. */
        data object Clean : Check

        /** Readable by JavaSteam. */
        data object Ok : Check

        /** Not usable; [why] says what is wrong in one sentence. */
        data class Unusable(val why: String) : Check
    }

    /** Looks at `<dir>/.DepotDownloader/` without changing anything. */
    fun check(dir: File): Check {
        val config = File(dir, DepotDownloader.CONFIG_DIR)
        if (!config.isDirectory) return Check.Clean
        val depotConfig = File(config, "depot.config")
        var sawSomething = false
        if (depotConfig.exists()) {
            sawSomething = true
            val bytes = try {
                depotConfig.readBytes()
            } catch (e: Exception) {
                return Check.Unusable("depot.config can't be read (${e.javaClass.simpleName}: ${e.message})")
            }
            val firstChar = bytes.firstOrNull { it.toInt().toChar() !in " \t\r\n" }?.toInt()?.toChar()
            if (firstChar != '{') {
                return Check.Unusable(
                    if (bytes.isEmpty() || firstChar == null) {
                        "depot.config is empty (probably cut off by a crash)"
                    } else {
                        "depot.config was written by another tool (${bytes.size} bytes, not JSON; " +
                            "the .NET DepotDownloader writes a compressed binary file)"
                    },
                )
            }
            try {
                // The same parser DepotDownloader uses. It sets a global that downloadApp loads again.
                DepotConfigStore.loadFromFile(depotConfig.toOkioPath())
            } catch (e: Exception) {
                return Check.Unusable("depot.config is not valid JSON for JavaSteam (probably cut off by a crash: ${e.javaClass.simpleName})")
            }
        }
        val manifests = config.listFiles { f -> f.isFile && f.name.endsWith(".manifest") }.orEmpty()
        for (m in manifests) {
            sawSomething = true
            val sha = File(m.path + ".sha")
            // A missing or wrong checksum makes DepotDownloader ignore the file; no problem.
            if (!sha.isFile || !sha.readBytes().contentEquals(sha1(m))) continue
            try {
                DepotManifest.loadFromFile(m.path)
            } catch (e: Exception) {
                return Check.Unusable("the saved manifest ${m.name} can't be read (${e.javaClass.simpleName})")
            }
        }
        return if (sawSomething) Check.Ok else Check.Clean
    }

    /**
     * Runs [check] and, if the bookkeeping is unusable, moves it aside. Returns a line for the
     * log when something was done, otherwise null.
     */
    fun prepare(dir: File): String? {
        val c = check(dir)
        if (c !is Check.Unusable) return null
        return moveAside(dir, c.why)
    }

    /** Moves `<dir>/.DepotDownloader` to `<dir>/.DepotDownloader.old` (deleting it if that fails). */
    fun moveAside(dir: File, why: String): String {
        val config = File(dir, DepotDownloader.CONFIG_DIR)
        val backup = File(dir, BACKUP_DIR)
        if (backup.exists()) backup.deleteRecursively()
        val what = when {
            config.renameTo(backup) -> "moved it to $BACKUP_DIR/"
            config.deleteRecursively() -> "deleted it (moving it failed)"
            else -> "could not move or delete it"
        }
        return "Download bookkeeping in ${DepotDownloader.CONFIG_DIR}/ is not usable: $why; $what. " +
            "Files already in the folder are checked and only missing or changed parts are downloaded."
    }

    /** True for exceptions that come from reading the bookkeeping files (see [check]). */
    fun isBookkeepingError(t: Throwable): Boolean {
        var e: Throwable? = t
        while (e != null) {
            if (e.javaClass.name.startsWith("kotlinx.serialization.")) return true
            if (e.stackTrace.any { it.className.contains("DepotConfigStore") || it.methodName == "loadManifestFromFile" }) return true
            e = e.cause
        }
        return false
    }

    private fun sha1(f: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-1")
        f.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest()
    }
}
