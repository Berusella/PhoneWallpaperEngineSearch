package io.github.berusella.wesearch.data

import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.logic.DEFAULT_GROUPS
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.Preset
import io.github.berusella.wesearch.logic.Presets
import io.github.berusella.wesearch.logic.RawFilterState
import io.github.berusella.wesearch.logic.RawPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File

/** The small files Browse keeps: filters.json, presets.json and settings.json. */
class BrowseStores(val filters: FilterStore, val presets: PresetStore, val settings: SettingsStore) {
    companion object {
        fun inDir(dir: File, log: (String) -> Unit = {}) = BrowseStores(
            FilterStore(File(dir, "filters.json"), log),
            PresetStore(File(dir, "presets.json"), log),
            SettingsStore(File(dir, "settings.json"), log),
        )
    }
}

/**
 * filters.json: the committed Browse filter, `{"v": 1, "state": {...}}`.
 *
 * Reading is tolerant: a file that isn't JSON is moved aside (JsonStore) and the defaults are
 * used; a bare state object (the web app's `we.filters.v1` shape, or anything written before
 * the file had a version) is accepted and gets [Filters.migrateSavedState] once; unknown or
 * disabled tags, unknown sorts and other bad values are dropped by [Filters.sanitizeState].
 */
class FilterStore(file: File, private val log: (String) -> Unit = {}) {
    private val store = JsonStore(file, JsonElement.serializer(), log)

    /** The saved filter, or null when there is none (first start). */
    fun load(): FilterState? {
        val root = store.read() as? JsonObject ?: return null
        return try {
            val versioned = root["v"] != null && root["state"] is JsonObject
            val raw = if (versioned) {
                JsonStore.JSON.decodeFromJsonElement<RawFilterState>(root["state"]!!)
            } else {
                Filters.migrateSavedState(JsonStore.JSON.decodeFromJsonElement<RawFilterState>(root))
            }
            Filters.sanitizeState(raw, DEFAULT_GROUPS)
        } catch (e: Exception) {
            log("filters.json has an unexpected shape (${e.javaClass.simpleName}); using the defaults")
            null
        }
    }

    /** A filter saved in an older place (stage 2 kept it in results-cache.json): sanitized and migrated. */
    fun fromLegacy(raw: RawFilterState?): FilterState? =
        raw?.let { Filters.sanitizeState(Filters.migrateSavedState(it), DEFAULT_GROUPS) }

    fun save(state: FilterState) {
        val obj = JsonObject(
            mapOf(
                "v" to JsonPrimitive(VERSION),
                "state" to JsonStore.JSON.encodeToJsonElement(RawFilterState.of(state)),
            ),
        )
        store.write(obj)
    }

    companion object {
        const val VERSION = 1
    }
}

/**
 * presets.json: a JSON array of `{id, name, state}`, the web app's `we.presets.v1` shape, so
 * the two stay interchangeable. A `{"presets": [...]}` object is read too. Entries that can't
 * be read are skipped one by one; the rest goes through [Presets.sanitizePresets].
 */
class PresetStore(file: File, private val log: (String) -> Unit = {}) {
    private val store = JsonStore(file, JsonElement.serializer(), log)

    fun load(): List<Preset> {
        val root = store.read() ?: return emptyList()
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root["presets"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        val raw = array.map { e ->
            try {
                JsonStore.JSON.decodeFromJsonElement<RawPreset>(e)
            } catch (ex: Exception) {
                null
            }
        }
        val skipped = raw.count { it == null }
        if (skipped > 0) log("presets.json: skipped $skipped unreadable entries")
        return Presets.sanitizePresets(raw, DEFAULT_GROUPS)
    }

    fun save(list: List<Preset>) {
        store.write(JsonArray(list.map { JsonStore.JSON.encodeToJsonElement(RawPreset.of(it)) }))
    }
}

/**
 * settings.json. Unknown values fall back to the defaults; [SettingsStore.load] migrates files
 * from before version 2 (Browse and Favorites shared one layout then).
 */
@Serializable
data class AppSettings(
    val v: Int = VERSION,
    /** Browse: "g3", "g2" or "list" (grid.js prefs.layout). */
    val layout: String = BrowseLayout.G3.wire,
    /** Favorites' own layout; null in files from before version 2 (then it is [layout]). */
    val favoritesLayout: String? = null,
    /** The filter sheet's "Show Web and Application types" switch. */
    val showWebApp: Boolean = false,
    /** The download folder as typed (validated before it is saved); null is Download/WE-Workshop. */
    val downloadDir: String? = null,
    /** Coil's disk cache limit in MB: one of [IMAGE_CACHE_CHOICES]. Read when the app starts. */
    val imageCacheMb: Int = DEFAULT_IMAGE_CACHE_MB,
    /** Detail plays an animated preview on its own (one at a time; grids never animate). */
    val animatePreviews: Boolean = false,
    /**
     * A finished Scene download is converted to `.mpkg` by itself (the Android app imports only
     * those). On by default: without it a downloaded Scene is of no use on the phone.
     */
    val convertAfterDownload: Boolean = true,
    /** The converter's size: "auto", "original", "half" or "quarter" (weworkshop.mpkg.Quality). */
    val convertQuality: String = "auto",
) {
    val quality: weworkshop.mpkg.Quality get() = weworkshop.mpkg.Quality.of(convertQuality)

    val browseLayout: BrowseLayout get() = BrowseLayout.of(layout)
    val favLayout: BrowseLayout get() = BrowseLayout.of(favoritesLayout ?: layout)

    companion object {
        const val VERSION = 2
        const val DEFAULT_IMAGE_CACHE_MB = 250
        val IMAGE_CACHE_CHOICES = listOf(100, 250, 500)

        /** Version 1 (or a damaged file) to the current shape: known layouts, a listed cache size, both layouts set. */
        fun migrate(s: AppSettings): AppSettings {
            val browse = BrowseLayout.of(s.layout)
            return s.copy(
                v = VERSION,
                layout = browse.wire,
                favoritesLayout = BrowseLayout.of(s.favoritesLayout ?: browse.wire).wire,
                imageCacheMb = s.imageCacheMb.takeIf { it in IMAGE_CACHE_CHOICES } ?: DEFAULT_IMAGE_CACHE_MB,
                downloadDir = s.downloadDir?.trim()?.takeIf { it.isNotEmpty() },
                convertQuality = weworkshop.mpkg.Quality.of(s.convertQuality).wire,
            )
        }
    }
}

class SettingsStore(file: File, log: (String) -> Unit = {}) {
    private val store = JsonStore(file, AppSettings.serializer(), log)

    fun load(): AppSettings = AppSettings.migrate(store.read() ?: AppSettings())

    fun save(s: AppSettings) = store.write(s)
}
