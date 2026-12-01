package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.Job
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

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
    /** project.json says "scene": what the conversion after a download goes by ([type] may come from the marker or the job). */
    val sceneProject: Boolean = false,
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
 * The Downloaded list: every item folder in the download folder (`library()`), each read through
 * [ItemFolder], plus the converted packages recognised by name. Pure file I/O, no Android.
 */
object Library {
    private val ID_RE = Regex("^[0-9]{1,20}$")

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

    /**
     * Every item folder in [root], newest first. Only numeric direct children are items, and only
     * with a job record or a sign of a download. [jobs] are the queue's records; [mpkgDir] the
     * converter's output folder.
     */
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
                val folder = ItemFolder.open(base, id) ?: return@mapNotNull null
                // A folder that only happens to have a number for a name (Pictures/2023 when the download
                // folder is Pictures) is not listed, so it is never offered for Delete (B-L5).
                if (byId[id] == null && !folder.hasSignsOfDownload()) return@mapNotNull null
                folder.read(byId[id])?.copy(converted = converted[id])
            }
            .sortedWith(compareByDescending<LibraryEntry> { it.completedAt ?: 0L }.thenByDescending { it.id })
        return LibraryState(loaded = true, items = items)
    }
}
