package io.github.berusella.wesearch.logic

import java.io.File
import java.io.IOException

/**
 * The download folder rules, ported from we-browser's `check_download_dir` and
 * `config.download_dir_problem` and narrowed to Android: the folder must lie in shared storage
 * (`/storage/emulated/0/...`), never in an app's private storage, a system directory, the
 * filesystem root or the top of shared storage itself.
 *
 * [check] resolves `..` and symlinks first ([File.getCanonicalFile]), so a path can't leave the
 * allowed area through either. With `create = true` it then creates the LAST path component only
 * (a missing parent is reported, not made) and proves the folder is writable with a real test
 * file, because access() can lie on Android's FUSE storage. Nothing else on disk is touched.
 */
object DownloadFolder {
    sealed interface Result {
        /** Usable; [dir] is the canonical folder. */
        data class Ok(val dir: File) : Result
        data class Problem(val message: String) : Result
    }

    /** Top-level folders of the device that are never a download folder. */
    private val SYSTEM_ROOTS = listOf(
        "/system", "/vendor", "/product", "/apex", "/proc", "/sys", "/dev", "/etc", "/bin", "/sbin",
        "/odm", "/oem", "/cache", "/config", "/acct", "/mnt", "/data", "/metadata", "/root",
    )

    /**
     * Why [input] can't be the download folder, or the canonical folder.
     *
     * @param sharedRoot shared external storage (`/storage/emulated/0`).
     * @param appPrivate this app's private folders (files, cache, external files dirs).
     * @param create true before using it: create the last component and test-write.
     */
    fun check(input: String, sharedRoot: File, appPrivate: List<File> = emptyList(), create: Boolean = true): Result {
        val text = input.trim()
        if (text.isEmpty()) return Result.Problem("Enter a folder path.")
        if (text.length > MAX_PATH || text.any { it == '\u0000' || it == '\n' || it == '\r' }) return Result.Problem("That is not a valid folder path.")
        if (!text.startsWith("/")) return Result.Problem("Use a full path that starts with ${sharedRoot.path}.")
        val path = try {
            File(text).canonicalFile
        } catch (e: IOException) {
            return Result.Problem("That is not a valid folder path.")
        }
        val root = try {
            sharedRoot.canonicalFile
        } catch (e: IOException) {
            sharedRoot.absoluteFile
        }
        placeProblem(path, root, appPrivate)?.let { return Result.Problem(it) }
        return diskProblem(path, create)?.let { Result.Problem(it) } ?: Result.Ok(path)
    }

    /** The path rules alone (no disk access beyond canonical paths). [path] and [root] are canonical. */
    fun placeProblem(path: File, root: File, appPrivate: List<File> = emptyList()): String? {
        val p = path.path
        if (p == "/") return "The filesystem root can't be the download folder."
        // App-private storage: this app's own folders, any app's Android/data or Android/obb, /data.
        val privateDirs = appPrivate.map { canonicalOrAbsolute(it).path }
        // Shared storage ignores letter case ("android/data" is Android/data), so these two compare without it (B-L6).
        if (privateDirs.any { isInsideIgnoreCase(p, it) }) return "That folder is app-private storage. Wallpaper Engine can't read it there."
        if (isInsideIgnoreCase(p, File(root, "Android").path)) return "Android/data and Android/obb belong to apps. Choose a folder outside Android."
        if (isInside(p, "/data")) return "That folder is app-private storage. Wallpaper Engine can't read it there."
        if (SYSTEM_ROOTS.any { isInside(p, it) } && !isInside(p, root.path)) return "That is a system folder. Choose a folder in shared storage."
        if (p == root.path) return "Choose a folder inside shared storage, not its top level."
        if (!isInside(p, root.path)) return "Only folders in shared storage (${root.path}) can be used."
        return null
    }

    /** `check_download_dir(create)`: the parent must exist; only the last component is created; a real write proves access. */
    fun diskProblem(dir: File, create: Boolean): String? {
        if (!dir.isDirectory) {
            if (dir.exists()) return "${dir.path} is a file, not a folder."
            val parent = dir.parentFile
            if (parent == null || !parent.isDirectory) return "The folder ${parent?.path ?: "/"} does not exist."
            if (!create) return null // made on the first download
            if (!dir.mkdir() && !dir.isDirectory) return "Can't create ${dir.path}. Allow All files access, then try again."
        }
        if (!create) return if (dir.canWrite()) null else "Can't write to ${dir.path}. Allow All files access, then try again."
        return try {
            val probe = File.createTempFile(".we-write-test.", "", dir)
            probe.delete()
            null
        } catch (e: IOException) {
            "Can't write to ${dir.path}. Allow All files access, then try again."
        } catch (e: SecurityException) {
            "Can't write to ${dir.path}. Allow All files access, then try again."
        }
    }

    /** [p] equals [dir] or lies below it (string prefix on whole path components). */
    fun isInside(p: String, dir: String): Boolean {
        val d = dir.trimEnd('/')
        if (d.isEmpty()) return true
        return p == d || p.startsWith("$d/")
    }

    fun isInsideIgnoreCase(p: String, dir: String): Boolean = isInside(p.lowercase(java.util.Locale.ROOT), dir.lowercase(java.util.Locale.ROOT))

    private fun canonicalOrAbsolute(f: File): File = try {
        f.canonicalFile
    } catch (e: IOException) {
        f.absoluteFile
    }

    const val MAX_PATH = 1024
}
