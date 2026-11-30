package io.github.berusella.wesearch.download

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale

/**
 * `<id>/.we-browser.json`, the marker we-browser's downloads.py writes, in the same JSON so the
 * web tool and the app agree about every folder:
 *
 *  - before a download starts: `{"id": "123", "state": "incomplete", "started_at": 1764460800.123}`
 *  - after a verified success: `{"id", "title", "state": "complete", "completed_at", "video",
 *    "preview", "size", "type", "already_present"}`; `video` is the main file (`scene.pkg` for a
 *    Scene), `type` is "Video", "Scene", "Web", "Application" or null, times are Unix seconds
 *    with a fraction, `size` is bytes on disk.
 *
 * Written like Python's `json.dump(data, f, indent=1)` (ASCII only, one-space indent), to a temp
 * file in the same folder that is then renamed over the marker.
 */
object Markers {
    const val NAME = ".we-browser.json"
    private const val MAX_READ = 2_000_000L
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Marker(
        val state: String?,
        val title: String?,
        val completedAtMs: Long?,
        val video: String?,
        val preview: String?,
        val size: Long?,
        val type: String?,
    ) {
        val complete: Boolean get() = state == "complete"
    }

    /** Null when missing, a symlink, too big, or not a JSON object. */
    fun read(dir: File): Marker? {
        val o = readJsonObject(File(dir, NAME)) ?: return null
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val completed = (o["completed_at"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        return Marker(
            state = str("state"),
            title = str("title"),
            completedAtMs = completed?.let { (it * 1000).toLong() },
            video = str("video"),
            preview = str("preview"),
            size = (o["size"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull,
            type = str("type"),
        )
    }

    /** project.json and the marker: plain small JSON objects only (downloads.py `_read_json`, BOM tolerated). */
    fun readJsonObject(f: File): JsonObject? = try {
        if (Files.isSymbolicLink(f.toPath()) || !f.isFile || f.length() > MAX_READ) {
            null
        } else {
            JSON.parseToJsonElement(f.readText(Charsets.UTF_8).removePrefix("\uFEFF")) as? JsonObject
        }
    } catch (e: Exception) {
        null
    }

    /** A value in a marker: the few JSON shapes it uses. */
    sealed interface V {
        data class Str(val s: String) : V
        data class Num(val text: String) : V
        data class Bool(val b: Boolean) : V
        data object Null : V
    }

    fun incompleteFields(id: Long, nowMs: Long): List<Pair<String, V>> =
        listOf("id" to V.Str(id.toString()), "state" to V.Str("incomplete"), "started_at" to seconds(nowMs))

    fun writeIncomplete(dir: File, id: Long, nowMs: Long) = write(dir, incompleteFields(id, nowMs))

    fun writeComplete(
        dir: File,
        id: Long,
        title: String,
        nowMs: Long,
        video: String,
        preview: String?,
        size: Long,
        type: String?,
        alreadyPresent: Boolean,
    ) = write(dir, completeFields(id, title, nowMs, video, preview, size, type, alreadyPresent))

    fun completeFields(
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
    fun seconds(ms: Long): V {
        val frac = String.format(Locale.US, "%03d", ms % 1000).trimEnd('0').ifEmpty { "0" }
        return V.Num("${ms / 1000}.$frac")
    }

    /** Python json.dump(indent=1, ensure_ascii=True) for one flat object. */
    fun encode(fields: List<Pair<String, V>>): String = buildString {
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

    private fun write(dir: File, fields: List<Pair<String, V>>) {
        if (Files.isSymbolicLink(dir.toPath())) throw java.io.IOException("refusing a symlinked item folder")
        val tmp = File.createTempFile(".tmp.", ".json", dir)
        try {
            tmp.writeText(encode(fields), Charsets.UTF_8)
            val target = File(dir, NAME)
            if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(target.toPath())) target.delete()
            if (!tmp.renameTo(target)) throw java.io.IOException("could not replace $NAME")
        } finally {
            tmp.delete()
        }
    }
}
