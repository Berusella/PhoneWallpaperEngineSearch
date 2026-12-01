package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import weworkshop.steam.ItemContent
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * One item folder, `<download folder>/<id>/`: where one item's files land, next to its marker
 * and DepotDownloader's bookkeeping. Every rule about such a folder lives here: path safety,
 * the marker (shared with we-browser), which files are the item's, the main file, the type,
 * when it counts as complete, and deleting it. Pure file I/O, no Android: JVM tests run it on
 * temp folders.
 *
 * Open one with [open]; the folder need not exist yet. The download queue calls [begin] before
 * a download and [finish] after a successful one; the Downloaded list, the converter and the
 * queue read it with [read].
 *
 * Ported from we-browser's downloads.py (`resolve_item_dir`, `inspect_item_dir`, `phone_status`,
 * `_entry`, `_complete`, `delete_download`, `_remove_if_only_marker`).
 */
class ItemFolder private constructor(val id: Long, val dir: File) {
    companion object {
        /** The marker's file name in the folder, shared with we-browser. */
        const val MARKER = ".we-browser.json"

        private val ID_RE = Regex("^[0-9]{1,20}$")
        private const val BOOKKEEPING = ".DepotDownloader"
        private const val BOOKKEEPING_OLD = ".DepotDownloader.old"
        private const val PROJECT = "project.json"
        private val PREVIEW_EXT = listOf(".gif", ".jpg", ".jpeg", ".png", ".webp")

        /**
         * `<root>/<id>`, when [id] is positive and that path (which need not exist) is a direct,
         * non-symlink child of the resolved [root]; null otherwise.
         */
        fun open(root: File, id: Long): ItemFolder? {
            if (id <= 0) return null
            val name = id.toString()
            if (!ID_RE.matches(name)) return null
            return try {
                val base = root.canonicalFile
                val p = File(base, name)
                if (Files.isSymbolicLink(p.toPath())) return null
                val rp = p.canonicalFile
                if (rp.parentFile != base || rp.name != name) null else ItemFolder(id, rp)
            } catch (_: IOException) {
                null
            }
        }

        /** "Video" for "video" and so on: how the marker and the list spell a project.json type. */
        private fun prettyType(t: String?): String? = when (t) {
            null, "" -> null
            "video" -> "Video"
            "scene" -> "Scene"
            "web" -> "Web"
            "application" -> "Application"
            else -> t.take(30)
        }

        /** Something to check before importing in the Android Wallpaper Engine app, or null (`phone_status`). */
        private fun phoneNote(type: String?, mainFound: Boolean): String? = when (type) {
            "video", "scene" ->
                if (mainFound) null
                else "${if (type == "video") "Wallpaper file" else "scene.pkg"} not found in the folder: check the download before importing."
            "web" -> "Web wallpapers are not listed as supported on Android and will probably not work."
            "application" -> "Application wallpapers are Windows-only and will not work on Android."
            else -> "Unknown wallpaper type: not checked against what the Android app supports."
        }
    }

    val path: String get() = dir.path

    /** The folder is there (a plain folder, not a symlink). */
    fun exists(): Boolean = Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)

    /** Bytes on disk, bookkeeping included; 0 when the folder is missing. */
    fun bytesOnDisk(): Long = if (exists()) inspect().size else 0L

    /**
     * A download starts: creates the folder and writes the `incomplete` marker, which stays until
     * [finish] replaces it. Throws [IOException] when the folder can't be created or written.
     */
    fun begin(nowMs: Long) {
        dir.mkdirs()
        Marker.write(dir, Marker.incomplete(id, nowMs))
    }

    /** How [finish] went. */
    sealed interface Finish {
        /**
         * Marked complete. [files] are the item's files (for the media scan), [bytes] the size on
         * disk, [phoneNote] something to check before importing, or null.
         */
        data class Complete(val mainFile: String, val files: List<File>, val bytes: Long, val phoneNote: String?) : Finish

        /** No wallpaper file in the folder: nothing written, the marker stays `incomplete`. */
        data object NoMainFile : Finish

        /** The complete marker could not be written. */
        data object MarkerNotWritten : Finish
    }

    /**
     * After the downloader reported a verified download: the main file (found by name, else the
     * largest top-level file) must be there; then the `complete` marker with [title] (or
     * project.json's title when blank), the main file, preview, size and type (`_complete`).
     */
    fun finish(title: String?, nowMs: Long): Finish {
        val info = inspect()
        val main = info.main ?: info.mainGuess
        if (main == null || info.topFiles == 0) return Finish.NoMainFile
        try {
            Marker.write(
                dir,
                Marker.complete(
                    id,
                    title = title?.ifBlank { null } ?: info.projectTitle.orEmpty(),
                    nowMs = nowMs,
                    video = main,
                    preview = info.preview,
                    size = info.size,
                    type = prettyType(info.type),
                    alreadyPresent = false,
                ),
            )
        } catch (_: Exception) {
            return Finish.MarkerNotWritten
        }
        return Finish.Complete(main, ItemContent.files(dir), info.size, phoneNote(info.type, info.main != null))
    }

    /**
     * What is in the folder, as the Downloaded list shows it (`_entry`); [job] is this id's job
     * record, if any. Null when the folder is missing or can't be read.
     *
     * Files are pre-allocated at full size, so only a complete marker (written after a verified
     * run) or, for folders neither this app nor the web app touched, a project.json whose main
     * file exists, count as complete.
     */
    fun read(job: Job? = null): LibraryEntry? {
        if (!dir.isDirectory) return null
        return try {
            entry(job)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * True when the folder carries a sign of a Workshop download: our or the web app's marker,
     * DepotDownloader's bookkeeping, or project.json. A numeric folder without one (Pictures/2023)
     * is not an item.
     */
    fun hasSignsOfDownload(): Boolean =
        listOf(MARKER, BOOKKEEPING, BOOKKEEPING_OLD, PROJECT).any { Files.exists(File(dir, it).toPath(), LinkOption.NOFOLLOW_LINKS) }

    sealed interface DeleteResult {
        data object Deleted : DeleteResult
        data object Missing : DeleteResult
        data class Refused(val reason: String) : DeleteResult
        data class Failed(val reason: String) : DeleteResult
    }

    /**
     * Removes the whole folder, bookkeeping included (`delete_download`). Refused for a symlink,
     * something that isn't a folder, when [expectedPath] (the folder the user confirmed) is not
     * this one, or while a job for it is queued or running ([jobState]). Never follows a symlink
     * inside the folder.
     */
    fun delete(jobState: JobState?, expectedPath: String? = null): DeleteResult {
        // The download folder may have changed since the list was read (B-L4).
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

    /** Removes the folder when it holds nothing but the marker: nothing was downloaded (`_remove_if_only_marker`). */
    fun removeIfOnlyMarker() {
        try {
            if (!Files.isSymbolicLink(dir.toPath()) && dir.isDirectory && dir.list()?.toList() == listOf(MARKER)) {
                File(dir, MARKER).delete()
                dir.delete()
            }
        } catch (_: Exception) {
            // best effort
        }
    }

    // ---- inside --------------------------------------------------------------------------

    /** What is on disk, without state decisions (`inspect_item_dir`). */
    private class Inspection(
        val projectTitle: String?,
        /** project.json "type", lower-cased. */
        val type: String?,
        val marker: Marker?,
        /** Bytes on disk, bookkeeping included. */
        val size: Long,
        /** Found by name: scene.pkg for a Scene, else project.json "file". */
        val main: String?,
        /** The largest other top-level file when [main] is null. */
        val mainGuess: String?,
        val preview: String?,
        /** The item's top-level files, project.json not counted. */
        val topFiles: Int,
    )

    private fun inspect(): Inspection {
        val project = readJsonObject(File(dir, PROJECT))
        fun pstr(k: String) = (project?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val marker = Marker.read(dir)
        var size = 0L
        val top = mutableListOf<Pair<String, Long>>()
        try {
            Files.walkFileTree(
                dir.toPath(),
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        size += attrs.size()
                        val name = file.fileName.toString()
                        // The top-level slice of the item's files (ItemContent); project.json is never the main file.
                        if (file.parent == dir.toPath() && attrs.isRegularFile && !ItemContent.isFolderEntry(name) && name != PROJECT) {
                            top += name to attrs.size()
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
        // A Scene's project.json "file" is scene.json, which lives inside scene.pkg: the package is the main file.
        if (type == "scene" && plainChild("scene.pkg") != null) main = "scene.pkg"
        if (main == null && project != null) main = plainChild(pstr("file"))?.name
        val guess = if (main == null) top.filter { it.first.substringBeforeLast('.').lowercase() != "preview" }.maxByOrNull { it.second }?.first else null
        var preview = plainChild(pstr("preview"))?.name?.takeIf { n -> PREVIEW_EXT.any { n.lowercase().endsWith(it) } }
        if (preview == null) preview = PREVIEW_EXT.firstOrNull { plainChild("preview$it") != null }?.let { "preview$it" }
        return Inspection(pstr("title"), type, marker, size, main, guess, preview, top.size)
    }

    /** dir/name when [name] is a plain file name of a regular, non-symlink file (`_plain_child`). */
    private fun plainChild(name: String?): File? {
        if (name.isNullOrEmpty() || '/' in name || '\\' in name || name == "." || name == "..") return null
        val f = File(dir, name)
        if (Files.isSymbolicLink(f.toPath()) || !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
        return f
    }

    private fun entry(job: Job?): LibraryEntry {
        val info = inspect()
        val m = info.marker
        var main = info.main
        if (m?.complete == true) plainChild(m?.video)?.let { main = it.name }
        val state = when {
            m?.complete == true && main != null -> LibraryEntry.State.COMPLETE
            m != null || job != null -> LibraryEntry.State.INCOMPLETE
            info.main != null -> LibraryEntry.State.FOUND_ON_DISK
            else -> LibraryEntry.State.INCOMPLETE
        }
        val guessed = main == null && info.mainGuess != null
        val name = main ?: info.mainGuess
        val mainPath = name?.let { File(dir, it).path }
        val title = m?.title?.takeIf { it.isNotBlank() } ?: info.projectTitle?.takeIf { it.isNotBlank() } ?: job?.title.orEmpty()
        var completedAt = if (m?.complete == true) m?.completedAtMs else null
        if (state != LibraryEntry.State.INCOMPLETE && completedAt == null && mainPath != null) {
            completedAt = File(mainPath).lastModified().takeIf { it > 0 }
        }
        return LibraryEntry(
            id = id,
            title = title.take(300),
            type = prettyType(info.type) ?: m?.type ?: job?.type,
            state = state,
            mainFile = name,
            mainGuessed = guessed,
            dirPath = dir.path,
            importPath = if (info.type == "scene") dir.path else mainPath,
            previewPath = info.preview?.let { File(dir, it).path },
            size = info.size,
            completedAt = completedAt,
            phoneNote = phoneNote(info.type, info.main != null),
            sceneProject = info.type == "scene",
        )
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

    /**
     * `<id>/.we-browser.json`, the marker we-browser's downloads.py writes, in the same JSON so
     * the web tool and the app agree about every folder:
     *
     *  - before a download starts: `{"id": "123", "state": "incomplete", "started_at": 1764460800.123}`
     *  - after a verified success: `{"id", "title", "state": "complete", "completed_at", "video",
     *    "preview", "size", "type", "already_present"}`; `video` is the main file (`scene.pkg`
     *    for a Scene), `type` is "Video", "Scene", "Web", "Application" or null, times are Unix
     *    seconds with a fraction, `size` is bytes on disk.
     *
     * Written like Python's `json.dump(data, f, indent=1)` (ASCII only, one-space indent), to a
     * temp file in the same folder that is then renamed over the marker.
     */
    private class Marker(
        val state: String?,
        val title: String?,
        val completedAtMs: Long?,
        val video: String?,
        val size: Long?,
        val type: String?,
    ) {
        val complete: Boolean get() = state == "complete"

        /** A value in a marker: the few JSON shapes it uses. */
        sealed interface V {
            data class Str(val s: String) : V
            data class Num(val text: String) : V
            data class Bool(val b: Boolean) : V
            data object Null : V
        }

        companion object {
            /** Null when missing, a symlink, too big, or not a JSON object. */
            fun read(dir: File): Marker? {
                val o = readJsonObject(File(dir, MARKER)) ?: return null
                fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val completed = (o["completed_at"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
                return Marker(
                    state = str("state"),
                    title = str("title"),
                    completedAtMs = completed?.let { (it * 1000).toLong() },
                    video = str("video"),
                    size = (o["size"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull,
                    type = str("type"),
                )
            }

            fun incomplete(id: Long, nowMs: Long): List<Pair<String, V>> =
                listOf("id" to V.Str(id.toString()), "state" to V.Str("incomplete"), "started_at" to seconds(nowMs))

            fun complete(
                id: Long,
                title: String,
                nowMs: Long,
                video: String,
                preview: String?,
                size: Long,
                type: String?,
                alreadyPresent: Boolean,
            ): List<Pair<String, V>> = listOf(
                "id" to V.Str(id.toString()),
                "title" to V.Str(title),
                "state" to V.Str("complete"),
                "completed_at" to seconds(nowMs),
                "video" to V.Str(video),
                "preview" to (preview?.let { V.Str(it) } ?: V.Null),
                "size" to V.Num(size.toString()),
                "type" to (type?.let { V.Str(it) } ?: V.Null),
                "already_present" to V.Bool(alreadyPresent),
            )

            /** Unix seconds with milliseconds, as Python's round(time.time(), 3) prints them. */
            private fun seconds(ms: Long): V {
                val frac = String.format(Locale.US, "%03d", ms % 1000).trimEnd('0').ifEmpty { "0" }
                return V.Num("${ms / 1000}.$frac")
            }

            /** Python json.dump(indent=1, ensure_ascii=True) for one flat object. */
            private fun encode(fields: List<Pair<String, V>>): String = buildString {
                append("{\n")
                fields.forEachIndexed { i, (k, v) ->
                    append(' ').append(ascii(k)).append(": ")
                    append(
                        when (v) {
                            is V.Str -> ascii(v.s)
                            is V.Num -> v.text
                            is V.Bool -> v.b.toString()
                            V.Null -> "null"
                        },
                    )
                    if (i < fields.lastIndex) append(',')
                    append('\n')
                }
                append('}')
            }

            private fun ascii(s: String): String = buildString {
                append('"')
                for (c in s) {
                    when {
                        c == '"' -> append("\\\"")
                        c == '\\' -> append("\\\\")
                        c == '\n' -> append("\\n")
                        c == '\r' -> append("\\r")
                        c == '\t' -> append("\\t")
                        c == '\b' -> append("\\b")
                        c == '\u000c' -> append("\\f")
                        c < ' ' || c.code > 126 -> append(String.format(Locale.US, "\\u%04x", c.code))
                        else -> append(c)
                    }
                }
                append('"')
            }

            fun write(dir: File, fields: List<Pair<String, V>>) {
                if (Files.isSymbolicLink(dir.toPath())) throw IOException("refusing a symlinked item folder")
                val tmp = File.createTempFile(".tmp.", ".json", dir)
                try {
                    tmp.writeText(encode(fields), Charsets.UTF_8)
                    val target = File(dir, MARKER)
                    if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(target.toPath())) target.delete()
                    if (!tmp.renameTo(target)) throw IOException("could not replace $MARKER")
                } finally {
                    tmp.delete()
                }
            }
        }
    }
}

private const val MAX_JSON_READ = 2_000_000L
private val LENIENT_JSON = Json { ignoreUnknownKeys = true; isLenient = true }

/** project.json and the marker: plain small JSON objects only (downloads.py `_read_json`, BOM tolerated). */
private fun readJsonObject(f: File): JsonObject? = try {
    if (Files.isSymbolicLink(f.toPath()) || !f.isFile || f.length() > MAX_JSON_READ) {
        null
    } else {
        LENIENT_JSON.parseToJsonElement(f.readText(Charsets.UTF_8).removePrefix("﻿")) as? JsonObject
    }
} catch (e: Exception) {
    null
}
