package io.github.berusella.wesearch.data

import io.github.berusella.wesearch.logic.FavSnapshot
import io.github.berusella.wesearch.logic.Favorites
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import weworkshop.steam.WorkshopItem
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * favorites.json and the app's one list of favorites. Every heart (tiles, list rows, the detail
 * screen, the Favorites tab) reads [list] and changes it here, so they stay in sync. The file
 * has the web app's export shape (`{"app": "we-browser", "version": 1, "favorites": [...]}`);
 * it is read tolerantly (a bare array too) and written after each change, in order, off the
 * main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesStore(
    file: File,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    private val store = JsonStore(file, JsonElement.serializer(), log)
    private val lock = Any()
    @Volatile private var loaded = false

    private val _list = MutableStateFlow<List<FavSnapshot>>(emptyList())

    /** Newest first. */
    val list: StateFlow<List<FavSnapshot>> = _list.asStateFlow()

    /** The last export or import result, for the Favorites tab ("12 added, 3 already present, 0 skipped."). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Reads the file once (small: at most 5000 snapshots). Called at start-up off the main thread; every change calls it too. */
    fun load() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val root = try {
                store.read()
            } catch (e: Exception) {
                log("favorites.json could not be read (${e.javaClass.simpleName})")
                null
            }
            val arr = when (root) {
                is JsonArray -> root
                is JsonObject -> root["favorites"]
                else -> null
            }
            _list.value = Favorites.sanitize(arr)
            if (_list.value.isNotEmpty()) log("Favorites: ${_list.value.size}")
            // A file saved by an older version can hold padded or repeated ids ("0123" next to "123"):
            // sanitize drops and canonicalises them, and the clean list is written back once.
            if (arr is JsonArray && !sameIds(arr, _list.value)) {
                log("favorites.json had invalid or repeated ids; saved a cleaned copy")
                save()
            }
        }
    }

    fun isFavorite(id: Long): Boolean {
        load()
        return Favorites.has(_list.value, id)
    }

    fun get(id: Long): FavSnapshot? {
        load()
        return Favorites.get(_list.value, id)
    }

    private fun change(f: (List<FavSnapshot>) -> List<FavSnapshot>): Boolean {
        load()
        val changed = synchronized(lock) {
            val before = _list.value
            val after = f(before)
            if (after === before || after == before) {
                false
            } else {
                _list.value = after
                true
            }
        }
        if (changed) save()
        return changed
    }

    /** Adds [item] at the front; false if it was there already. */
    fun add(item: WorkshopItem): Boolean = change { Favorites.add(it, item, clock()) }

    /** Removes [id]; returns the removed snapshot (for Undo), or null. */
    fun remove(id: Long): FavSnapshot? {
        val snap = get(id) ?: return null
        return if (change { Favorites.remove(it, id) }) snap else null
    }

    /** Undo of a removal: back in its old place. */
    fun restore(snap: FavSnapshot) {
        change { Favorites.restore(it, snap) }
    }

    /** True when [item] is a favorite afterwards. */
    fun toggle(item: WorkshopItem): Boolean {
        if (isFavorite(item.id)) {
            remove(item.id)
            return false
        }
        add(item)
        return true
    }

    /** Keeps a favorite's snapshot fresh after the detail screen loaded the full item (favRefresh). */
    fun refresh(item: WorkshopItem) {
        if (isFavorite(item.id)) change { Favorites.refresh(it, item) }
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun save() {
        scope.launch(io) {
            val snapshot = _list.value
            try {
                store.write(Favorites.export(snapshot, clock()))
            } catch (e: Exception) {
                log("Could not save favorites.json: ${e.javaClass.simpleName}")
            }
        }
    }

    // ---- export and import (the Storage Access Framework hands us the streams) ----------

    /** The export file's text (the web app's format). */
    fun exportText(): String {
        load()
        return EXPORT_JSON.encodeToString(JsonElement.serializer(), Favorites.export(_list.value, clock()))
    }

    /** Writes the export into [open]'s stream on a background thread and reports in [message]. */
    fun exportTo(open: () -> OutputStream?) {
        scope.launch(io) {
            val n = _list.value.size
            _message.value = try {
                val out = open() ?: throw java.io.IOException("the file could not be opened")
                out.use { it.write(exportText().toByteArray(Charsets.UTF_8)) }
                log("Favorites exported: $n")
                "Exported $n ${if (n == 1) "favorite" else "favorites"}."
            } catch (e: Exception) {
                log("Favorites export failed: ${e.javaClass.simpleName}")
                "Export failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** Reads an export file (at most 5 MB) from [open], merges it and reports in [message]. */
    fun importFrom(open: () -> InputStream?) {
        scope.launch(io) {
            _message.value = try {
                val input = open() ?: throw java.io.IOException("the file could not be opened")
                val bytes = input.use { readCapped(it, Favorites.MAX_IMPORT_BYTES) }
                if (bytes == null) "That file is too large to be a favorites export." else importText(bytes.toString(Charsets.UTF_8))
            } catch (e: Exception) {
                log("Favorites import failed: ${e.javaClass.simpleName}")
                "Import failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** Merges an export file's text; returns the message for the user. */
    fun importText(text: String): String {
        val raw = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            return "That file is not valid JSON."
        }
        load()
        var result: Favorites.MergeResult? = null
        change { list ->
            val r = Favorites.merge(list, raw)
            result = r
            if (r is Favorites.MergeResult.Ok) r.list else list
        }
        val r = result ?: return "This file is not a favorites export."
        if (r is Favorites.MergeResult.Ok) log("Favorites import: ${r.added} added, ${r.duplicates} duplicates, ${r.invalid} invalid")
        return Favorites.importMessage(r)
    }

    companion object {
        private val EXPORT_JSON = Json { prettyPrint = false }

        /** True when [raw]'s entries carry exactly [clean]'s ids as strings, in order (nothing dropped or rewritten). */
        private fun sameIds(raw: JsonArray, clean: List<FavSnapshot>): Boolean {
            if (raw.size != clean.size) return false
            return raw.indices.all { i ->
                val p = (raw[i] as? JsonObject)?.get("id") as? kotlinx.serialization.json.JsonPrimitive
                p != null && p.isString && p.content == clean[i].id
            }
        }

        /** The stream's bytes, or null when it holds more than [max]. */
        fun readCapped(input: InputStream, max: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > max) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
