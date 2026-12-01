package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** What one `<download folder>/<id>/` holds, as the Downloaded list shows it. */
data class LibraryEntry(
    val id: Long,
    val title: String,
    /** "Video", "Scene", "Web", "Application", something else from project.json, or null. */
    val type: String?,
    val state: State,
    /** The main file's name: the video, or scene.pkg for a Scene; the largest file when [mainGuessed]. */
    val mainFile: String?,
    val mainGuessed: Boolean,
    val dirPath: String,
    /** What to import in the Wallpaper Engine app: a Scene's folder, a Video's file. */
    val importPath: String?,
    val previewPath: String?,
    /** Bytes on disk, bookkeeping included. */
    val size: Long,
    /** Epoch ms: the marker's completion time, else the main file's modification time. */
    val completedAt: Long?,
    /** Something to check before importing (Web, Application, unknown type, main file missing). */
    val phoneNote: String?,
    /** A converted package for this id in `Download/WE-Mpkg` (Scenes), recognised by its file name. */
    val converted: ConvertedFile? = null,
) {
    enum class State { COMPLETE, INCOMPLETE, FOUND_ON_DISK }

    val complete: Boolean get() = state != State.INCOMPLETE
}

/** A `<id> - <title>.mpkg` file in the converter's output folder. */
data class ConvertedFile(val name: String, val path: String, val bytes: Long, val modifiedAt: Long)

/** The Downloaded list: [loaded] once the folder has been read at least once. */
data class LibraryState(
    val loaded: Boolean = false,
    val items: List<LibraryEntry> = emptyList(),
    val problem: String? = null,
) {
    val downloadedIds: Set<Long> get() = items.filter { it.complete }.mapTo(HashSet()) { it.id }
    fun entry(id: Long): LibraryEntry? = items.firstOrNull { it.id == id }
}

/**
 * Reads the download folder: a port of we-browser's `inspect_item_dir`, `phone_status`,
 * `_entry`/`library()` and `resolve_item_dir`. Pure file I/O, no Android, so JVM tests run it
 * on temp folders.
 *
 * Only numeric direct children are items. Inside one, `.DepotDownloader/` (DepotDownloader's
 * bookkeeping, ours or the .NET tool's), `.DepotDownloader.old/` (bookkeeping we moved aside),
 * the marker and project.json are not wallpaper files. Files are pre-allocated at full size,
 * so only a complete marker (written after a verified run) or, for folders this app and the
 * web app never touched, a project.json whose main file exists, count as complete.
 */
object Library {
    private val ID_RE = Regex("^[0-9]{1,20}$")
    const val BOOKKEEPING = ".DepotDownloader"
    const val BOOKKEEPING_OLD = ".DepotDownloader.old"
    const val PROJECT = "project.json"
    private val PREVIEW_EXT = listOf(".gif", ".jpg", ".jpeg", ".png", ".webp")

    /** What is on disk in one item folder, without state decisions (`inspect_item_dir`). */
    data class Inspection(
        val projectTitle: String?,
        /** project.json "type", lower-cased. */
        val type: String?,
        val marker: Markers.Marker?,
        val size: Long,
        /** Found by name: the video from project.json "file", or scene.pkg for a Scene. */
        val main: String?,
        /** The largest other file when [main] is null. */
        val mainGuess: String?,
        val preview: String?,
        /** Plain files at the top, without bookkeeping. */
        val files: Int,
    )

    fun isBookkeeping(name: String) =
        name == BOOKKEEPING || name == BOOKKEEPING_OLD || name == Markers.NAME || name == PROJECT || name.startsWith(".we-write-test.") ||
            (name.startsWith(".tmp.") && name.endsWith(".json"))

    fun inspect(dir: File): Inspection {
        val project = Markers.readJsonObject(File(dir, PROJECT))
        fun pstr(k: String) = (project?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val marker = Markers.read(dir)
        var size = 0L
        val top = mutableListOf<Pair<String, Long>>()
        try {
            Files.walkFileTree(
                dir.toPath(),
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        size += attrs.size()
                        if (file.parent == dir.toPath() && attrs.isRegularFile && !isBookkeeping(file.fileName.toString())) {
                            top += file.fileName.toString() to attrs.size()
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
                },
            )
        } catch (_: IOException) {
            // unreadable folder: what we have so far
        }
        val type = pstr("type")?.trim()?.lowercase()
        var main: String? = null
        if (type == "scene" && plainChild(dir, "scene.pkg") != null) main = "scene.pkg"
        if (main == null && project != null) main = plainChild(dir, pstr("file"))?.name
        val guess = if (main == null) top.filter { it.first.substringBeforeLast('.').lowercase() != "preview" }.maxByOrNull { it.second }?.first else null
        var preview = plainChild(dir, pstr("preview"))?.name?.takeIf { n -> PREVIEW_EXT.any { n.lowercase().endsWith(it) } }
        if (preview == null) preview = PREVIEW_EXT.firstOrNull { plainChild(dir, "preview$it") != null }?.let { "preview$it" }
        return Inspection(pstr("title"), type, marker, size, main, guess, preview, top.size)
    }

    /** dir/name when [name] is a plain file name of a regular, non-symlink file (`_plain_child`). */
    fun plainChild(dir: File, name: String?): File? {
        if (name.isNullOrEmpty() || '/' in name || '\\' in name || name == "." || name == "..") return null
        val f = File(dir, name)
        if (Files.isSymbolicLink(f.toPath()) || !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
        return f
    }

    /** (type unverified, note) for the Android Wallpaper Engine app (`phone_status`). */
    fun phoneStatus(type: String?, mainFound: Boolean): Pair<Boolean, String?> = when (type) {
        "video", "scene" ->
            if (mainFound) false to null
            else true to "${if (type == "video") "Wallpaper file" else "scene.pkg"} not found in the folder: check the download before importing."
        "web" -> true to "Web wallpapers are not listed as supported on Android and will probably not work."
        "application" -> true to "Application wallpapers are Windows-only and will not work on Android."
        else -> true to "Unknown wallpaper type: not checked against what the Android app supports."
    }

    fun prettyType(t: String?): String? = when (t) {
        null, "" -> null
        "video" -> "Video"
        "scene" -> "Scene"
        "web" -> "Web"
        "application" -> "Application"
        else -> t.take(30)
    }

    /** One folder as a list entry (`_entry`); [job] is this id's job record, if any. */
    fun entry(id: Long, dir: File, job: Job?): LibraryEntry {
        val info = inspect(dir)
        val m = info.marker
        var main = info.main
        if (m?.complete == true) plainChild(dir, m?.video)?.let { main = it.name }
        val state = when {
            m?.complete == true && main != null -> LibraryEntry.State.COMPLETE
            m != null || job != null -> LibraryEntry.State.INCOMPLETE
            info.main != null -> LibraryEntry.State.FOUND_ON_DISK
            else -> LibraryEntry.State.INCOMPLETE
        }
        val guessed = main == null && info.mainGuess != null
        val name = main ?: info.mainGuess
        val mainPath = name?.let { File(dir, it).path }
        val type = prettyType(info.type) ?: m?.type ?: job?.type
        val note = phoneStatus(info.type, info.main != null).second
        val title = m?.title?.takeIf { it.isNotBlank() } ?: info.projectTitle?.takeIf { it.isNotBlank() } ?: job?.title.orEmpty()
        var completedAt = if (m?.complete == true) m?.completedAtMs else null
        if (state != LibraryEntry.State.INCOMPLETE && completedAt == null && mainPath != null) {
            completedAt = File(mainPath).lastModified().takeIf { it > 0 }
        }
        return LibraryEntry(
            id = id,
            title = title.take(300),
            type = type,
            state = state,
            mainFile = name,
            mainGuessed = guessed,
            dirPath = dir.path,
            importPath = if (info.type == "scene") dir.path else mainPath,
            previewPath = info.preview?.let { File(dir, it).path },
            size = info.size,
            completedAt = completedAt,
            phoneNote = note,
        )
    }

    /**
     * Converted packages in [dir] by item id: plain files named `<id> - <title>.mpkg` or
     * `<id>.mpkg` (the newest when there are several). Part files and other names are ignored.
     */
    fun convertedFiles(dir: File?): Map<Long, ConvertedFile> {
        if (dir == null || !dir.isDirectory) return emptyMap()
        val out = HashMap<Long, ConvertedFile>()
        for (f in dir.listFiles().orEmpty()) {
            val id = weworkshop.mpkg.OutputNames.idOf(f.name) ?: continue
            if (Files.isSymbolicLink(f.toPath()) || !f.isFile) continue
            val c = ConvertedFile(f.name, f.path, f.length(), f.lastModified())
            if ((out[id]?.modifiedAt ?: Long.MIN_VALUE) < c.modifiedAt) out[id] = c
        }
        return out
    }

    /** Every item folder in [root], newest first (`library()`). [jobs] are the queue's records; [mpkgDir] the converter's output folder. */
    fun scan(root: File, jobs: List<Job>, mpkgDir: File? = null): LibraryState {
        if (!root.isDirectory) return LibraryState(loaded = true)
        val base = try {
            root.canonicalFile
        } catch (e: IOException) {
            return LibraryState(loaded = true, problem = "Can't read the download folder (${e.javaClass.simpleName}).")
        }
        val names = base.list()
            ?: return LibraryState(loaded = true, problem = "Can't read the download folder. Allow All files access, then try again.")
        val byId = jobs.associateBy { it.id }
        val converted = try {
            convertedFiles(mpkgDir)
        } catch (_: Exception) {
            emptyMap()
        }
        val items = names
            .filter { ID_RE.matches(it) && Files.isDirectory(File(base, it).toPath(), LinkOption.NOFOLLOW_LINKS) }
            .mapNotNull { n ->
                // Only the canonical spelling of an id ("0123" is not item 123): two folders for one id
                // would be two rows with one key, and Delete would act on the other folder (B-L4, D-L2).
                val id = n.toLongOrNull()?.takeIf { it > 0 && it.toString() == n } ?: return@mapNotNull null
                val dir = resolveItemDir(base, n) ?: return@mapNotNull null
                // A folder that only happens to have a number for a name (Pictures/2023 when the download
                // folder is Pictures) is not listed, so it is never offered for Delete (B-L5).
                if (byId[id] == null && !looksLikeItem(dir)) return@mapNotNull null
                try {
                    entry(id, dir, byId[id]).copy(converted = converted[id])
                } catch (_: Exception) {
                    null
                }
            }
            .sortedWith(compareByDescending<LibraryEntry> { it.completedAt ?: 0L }.thenByDescending { it.id })
        return LibraryState(loaded = true, items = items)
    }

    /** True when [dir] carries a sign of a Workshop download: our or the web app's marker, DepotDownloader's bookkeeping, or project.json. */
    fun looksLikeItem(dir: File): Boolean =
        listOf(Markers.NAME, BOOKKEEPING, BOOKKEEPING_OLD, PROJECT).any { Files.exists(File(dir, it).toPath(), LinkOption.NOFOLLOW_LINKS) }

    /** The entry for [id], or null when there is no folder. */
    fun entryFor(root: File, id: Long, job: Job?): LibraryEntry? {
        val dir = resolveItemDir(root, id.toString()) ?: return null
        if (!dir.isDirectory) return null
        return try {
            entry(id, dir, job)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * `<root>/<id>` resolved, when [id] is 1 to 20 digits and the folder (which need not exist)
     * is a direct, non-symlink child of the resolved [root]; null otherwise (`resolve_item_dir`).
     */
    fun resolveItemDir(root: File, id: String): File? {
        if (!ID_RE.matches(id)) return null
        return try {
            val base = root.canonicalFile
            val p = File(base, id)
            if (Files.isSymbolicLink(p.toPath())) return null
            val rp = p.canonicalFile
            if (rp.parentFile != base || rp.name != id) null else rp
        } catch (_: IOException) {
            null
        }
    }

    sealed interface DeleteResult {
        data object Deleted : DeleteResult
        data object Missing : DeleteResult
        data class Refused(val reason: String) : DeleteResult
        data class Failed(val reason: String) : DeleteResult
    }

    /**
     * Removes the whole `<root>/<id>` folder, bookkeeping included (`delete_download`). Refused for
     * an unsafe id or path, a symlink, something that isn't a folder, or while a job for it is
     * queued or running ([jobState]). Never follows a symlink inside the folder.
     */
    fun delete(root: File, id: String, jobState: JobState?, expectedPath: String? = null): DeleteResult {
        val dir = resolveItemDir(root, id) ?: return DeleteResult.Refused("not a Workshop item folder")
        // The folder the user confirmed must be the one this would remove (the download folder may have
        // changed since the list was read, B-L4).
        if (expectedPath != null && !samePath(File(expectedPath), dir)) {
            return DeleteResult.Refused("the download folder changed; open the list again")
        }
        if (jobState?.active == true) return DeleteResult.Refused("the download is queued or running; cancel it first")
        val p = dir.toPath()
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return DeleteResult.Missing
        if (Files.isSymbolicLink(p) || !Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) return DeleteResult.Refused("not a plain item folder")
        return try {
            deleteTree(p)
            DeleteResult.Deleted
        } catch (e: IOException) {
            DeleteResult.Failed("Could not delete the folder (${e.javaClass.simpleName}).")
        }
    }

    private fun samePath(a: File, b: File): Boolean = try {
        a.canonicalFile == b.canonicalFile
    } catch (_: IOException) {
        false
    }

    /** Deletes [top] and everything under it; symlinks are removed, never followed. */
    private fun deleteTree(top: Path) {
        Files.walkFileTree(
            top,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    /** Removes [dir] when it holds nothing but our marker (nothing was downloaded; `_remove_if_only_marker`). */
    fun removeIfOnlyMarker(dir: File) {
        try {
            if (!Files.isSymbolicLink(dir.toPath()) && dir.isDirectory && dir.list()?.toList() == listOf(Markers.NAME)) {
                File(dir, Markers.NAME).delete()
                dir.delete()
            }
        } catch (_: Exception) {
            // best effort
        }
    }
}
