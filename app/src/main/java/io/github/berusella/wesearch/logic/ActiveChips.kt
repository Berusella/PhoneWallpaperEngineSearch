package io.github.berusella.wesearch.logic

import weworkshop.steam.WorkshopTag

/**
 * The chips after the sort menu and the quick toggles (filters.js renderActiveChips): one per
 * included or excluded tag, except tags an active quick toggle already shows; the match mode
 * when it is not "group" and something is included; the size limit ("≤ 250 MB"); then
 * "Clear all". The search text and the
 * sort have their own controls, so they get no chip.
 */
object ActiveChips {
    enum class Kind { INCLUDE, EXCLUDE, MATCH, SIZE }

    /** [key] is the tag key ("Genre:Anime"); null for the match-mode and size chips. */
    data class Chip(val key: String?, val label: String, val kind: Kind) {
        /** What a screen reader says for the remove action. */
        val spoken: String
            get() = when (kind) {
                Kind.INCLUDE -> "Included $label. Remove"
                Kind.EXCLUDE -> "Excluded $label. Remove"
                Kind.MATCH -> "$label. Reset to Per group"
                Kind.SIZE -> "File size $label. Remove"
            }
    }

    /** Short label for a tag key; names Asset Genre shares with Genre get their group ("Asset Genre: Anime"). */
    fun tagLabel(key: String, groups: Map<String, List<WorkshopTag>>? = DEFAULT_GROUPS): String {
        val (g, t) = Filters.splitKey(key)
        val info = groups?.get(g)?.firstOrNull { it.name == t }
        return if (info?.sharedWith != null) "$g: $t" else t
    }

    fun chips(state: FilterState, groups: Map<String, List<WorkshopTag>>? = DEFAULT_GROUPS): List<Chip> {
        val out = mutableListOf<Chip>()
        if (state.match != "group" && Filters.tagsWith(state, TagValue.INC).isNotEmpty()) {
            val m = Filters.MATCH_MODES.firstOrNull { it.value == state.match }
            out += Chip(null, "Combine: " + (m?.label ?: state.match), Kind.MATCH)
        }
        state.maxSizeMb?.let { out += Chip(null, SizeFilter.chipLabel(it), Kind.SIZE) }
        val quickKeys = HashSet<String>()
        for (q in QuickToggles.Quick.entries) {
            if (QuickToggles.quickOn(state, q, groups)) quickKeys += QuickToggles.quickTarget(q, groups)
        }
        for (v in listOf(TagValue.INC, TagValue.EXC)) {
            for (k in Filters.tagsWith(state, v)) {
                if (k in quickKeys) continue
                out += Chip(k, tagLabel(k, groups), if (v == TagValue.INC) Kind.INCLUDE else Kind.EXCLUDE)
            }
        }
        return out
    }

    /** "Clear all" shows when there is anything to clear: chips (the size limit too), tags, search text or a non-default sort. */
    fun showClearAll(state: FilterState, chips: List<Chip> = chips(state)): Boolean =
        chips.isNotEmpty() || Filters.countTags(state) > 0 || state.q.isNotBlank() || !Filters.isDefaultSort(state)

    /** The state after the chip's remove action. */
    fun remove(state: FilterState, chip: Chip): FilterState {
        if (chip.kind == Kind.MATCH) return state.copy(match = "group")
        if (chip.kind == Kind.SIZE) return state.copy(maxSizeMb = null)
        return Filters.setTag(state, chip.key ?: return state, null)
    }
}
