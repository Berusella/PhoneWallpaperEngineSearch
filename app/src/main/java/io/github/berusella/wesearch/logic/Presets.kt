package io.github.berusella.wesearch.logic

import kotlinx.serialization.Serializable
import weworkshop.steam.WorkshopTag

/** A saved filter: tags, match mode, sort and search text under a name (core.js presets). */
data class Preset(val id: String, val name: String, val state: FilterState)

/** A preset as stored (the web app's `we.presets.v1` entries): every field may be missing or wrong. */
@Serializable
data class RawPreset(val id: String? = null, val name: String? = null, val state: RawFilterState? = null) {
    companion object {
        fun of(p: Preset) = RawPreset(p.id, p.name, RawFilterState.of(p.state))
    }
}

/** Ports of sanitizePresets, savePreset, renamePreset and deletePreset. Lists are never modified in place. */
object Presets {
    const val MAX_PRESETS = 50
    const val MAX_NAME = 60

    /**
     * Valid presets from stored data: at most [MAX_PRESETS] entries are looked at, entries
     * without a usable name are dropped, the id falls back to the name, states are sanitized
     * (unknown or disabled tags dropped when [groups] is given).
     */
    fun sanitizePresets(raw: List<RawPreset?>?, groups: Map<String, List<WorkshopTag>>? = null): List<Preset> {
        if (raw == null) return emptyList()
        val out = mutableListOf<Preset>()
        for (p in raw.take(MAX_PRESETS)) {
            val name = cleanName(p?.name)
            if (p == null || name.isEmpty()) continue
            val id = p.id?.takeIf { it.isNotEmpty() } ?: p.name!!
            out += Preset(id, name, Filters.sanitizeState(p.state, groups)) // no state: the defaults, as in core.js
        }
        return out
    }

    /**
     * Saves [state] under [name]. A preset with the same name (any case) is overwritten and
     * keeps its id and place; otherwise a new one with [newId] is appended. A blank name
     * changes nothing.
     */
    fun savePreset(list: List<Preset>, name: String?, state: FilterState, newId: String): List<Preset> {
        val n = cleanName(name)
        if (n.isEmpty()) return list
        val existing = find(list, n)
        if (existing != null) return list.map { if (it === existing) Preset(it.id, n, state) else it }
        if (list.size >= MAX_PRESETS) return list
        return list + Preset(newId, n, state)
    }

    /**
     * True when saving under [name] would change nothing because [MAX_PRESETS] exist and no
     * preset has that name (replacing one by name still works). The save dialog says so.
     */
    fun isFullFor(list: List<Preset>, name: String?): Boolean = list.size >= MAX_PRESETS && find(list, name) == null

    fun renamePreset(list: List<Preset>, id: String, name: String?): List<Preset> {
        val n = cleanName(name)
        if (n.isEmpty()) return list
        return list.map { if (it.id == id) it.copy(name = n) else it }
    }

    fun deletePreset(list: List<Preset>, id: String): List<Preset> = list.filter { it.id != id }

    /** The preset named [name] (any case, after cleaning), if any; the save dialog asks before replacing it. */
    fun find(list: List<Preset>, name: String?): Preset? {
        val lower = cleanName(name).lowercase()
        if (lower.isEmpty()) return null
        return list.firstOrNull { it.name.lowercase() == lower }
    }

    /**
     * A name as stored: control characters (line breaks, tabs) become spaces, runs of spaces
     * collapse, trimmed, at most [MAX_NAME] characters without cutting a surrogate pair.
     */
    fun cleanName(name: String?): String {
        if (name == null) return ""
        val flat = buildString(name.length) {
            for (c in name) append(if (Character.isISOControl(c) || Character.isWhitespace(c)) ' ' else c)
        }
        val t = flat.replace(Regex(" {2,}"), " ").trim()
        if (t.length <= MAX_NAME) return t
        var end = MAX_NAME
        if (Character.isHighSurrogate(t[end - 1])) end--
        return t.substring(0, end).trimEnd()
    }

    /** "2 tags, Popular: This week, ≤ 250 MB, "cat"" (filters.js presetSummary plus the size limit). */
    fun summary(s: FilterState): String {
        val n = Filters.countTags(s)
        val parts = mutableListOf(if (n == 1) "1 tag" else "$n tags", Filters.sortLabel(s))
        s.maxSizeMb?.let { parts += SizeFilter.chipLabel(it) }
        if (s.q.isNotBlank()) parts += "\"" + s.q.trim() + "\""
        return parts.joinToString(", ")
    }
}
