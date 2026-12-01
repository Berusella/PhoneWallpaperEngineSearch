package io.github.berusella.wesearch.data

import androidx.core.util.AtomicFile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One JSON file in the app's files folder, written atomically (AtomicFile: write a new file,
 * then rename), so a crash or a full disk never leaves half a file behind. A file that can't
 * be read or parsed is moved aside to `<name>.corrupt` and treated as missing; the app then
 * starts from defaults instead of failing every time.
 *
 * Not thread-safe by itself; callers serialise access (all writes go through one place).
 */
class JsonStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val log: (String) -> Unit = {},
) {
    private val atomic = AtomicFile(file)

    @Synchronized
    fun read(): T? {
        if (!file.exists() && !File(file.path + ".new").exists()) return null
        return try {
            val text = atomic.readFully().toString(Charsets.UTF_8)
            JSON.decodeFromString(serializer, text)
        } catch (e: Exception) {
            log("${file.name} could not be read (${e.javaClass.simpleName}); starting from defaults")
            // A free slot first, so a second bad read doesn't remove the only copy of the first; the
            // last slot is replaced once all three are taken (review 1, B-L12).
            val slots = listOf(".corrupt", ".corrupt.2", ".corrupt.3").map { File(file.path + it) }
            val aside = slots.firstOrNull { !it.exists() } ?: slots.last()
            aside.delete()
            if (!file.renameTo(aside)) file.delete()
            null
        }
    }

    @Synchronized
    fun write(value: T) {
        file.parentFile?.mkdirs()
        val bytes = JSON.encodeToString(serializer, value).toByteArray(Charsets.UTF_8)
        val out = atomic.startWrite()
        try {
            out.write(bytes)
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    @Synchronized
    fun delete() {
        atomic.delete()
    }

    companion object {
        /** Lenient enough for files written by older versions (unknown keys, numbers as strings). */
        val JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            explicitNulls = false
            encodeDefaults = true
        }
    }
}
