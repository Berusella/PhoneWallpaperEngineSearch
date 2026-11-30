package io.github.berusella.wesearch.logic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import weworkshop.steam.WorkshopTag
import java.text.Normalizer
import java.util.Locale

/** "Find a tag": case- and accent-insensitive substring match on the tag name or its group's name. */
object TagFind {
    private val MARKS = Regex("\\p{Mn}+")

    /** Lower case, accents removed, trimmed: "Ánime " -> "anime". */
    fun fold(s: String): String =
        MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT).trim()

    /** [query] is already folded; empty matches everything. */
    fun matches(group: String, tag: String, query: String): Boolean =
        query.isEmpty() || fold(tag).contains(query) || fold(group).contains(query)
}

/** One tri-state row in the sheet. [value] null is off. */
data class TagRowModel(
    val key: String,
    val name: String,
    val total: Int?,
    val value: TagValue?,
    val disabled: Boolean,
)

/** One group section of the sheet, ready to draw. */
data class GroupModel(
    val name: String,
    val rows: List<TagRowModel>,
    /** Tags of this group in the draft (included or excluded), for "N selected". */
    val selected: Int,
    /** Rows in the group when it can be collapsed (a long group, no search); null otherwise. */
    val collapsibleCount: Int?,
    /** Collapsed now: [rows] holds the first [Filters.COLLAPSED_COUNT] plus selected ones. */
    val collapsed: Boolean,
    /** The Type group without a search: the Web/Application switch and its notes. */
    val typeExtras: Boolean,
    /** The Web/Application switch is on and Application is listed (disabled): say why. */
    val applicationNote: Boolean,
    /** Asset Genre without a search: the note about names shared with Genre. */
    val sharedNote: Boolean,
)

/**
 * The sheet's groups for a draft (filters.js renderGroups): Type, Age Rating and Resolution
 * first; long groups ordered by Workshop total and collapsed to 8 (selected tags always stay
 * visible); portrait resolutions first within Resolution; Web and Application hidden unless
 * [showWebApp] or selected; a search shows matching rows only, across all groups, never
 * collapsed, and leaves out groups without a match.
 */
object FilterSheetModel {
    const val TYPE = "Type"

    fun groups(
        groups: Map<String, List<WorkshopTag>>,
        draft: FilterState,
        showWebApp: Boolean,
        expanded: Set<String>,
        query: String,
    ): List<GroupModel> {
        val q = TagFind.fold(query)
        val order = Filters.displayOrder().filter { it in groups } + groups.keys.filter { it !in Filters.GROUP_ORDER }
        val portrait = QuickToggles.portraitKeys(groups).map { Filters.splitKey(it).second }.toSet()
        val out = mutableListOf<GroupModel>()
        for (g in order) {
            val all = groups[g] ?: continue
            var tags = all
            val isLong = g in Filters.LONG_GROUPS
            if (isLong) tags = tags.sortedByDescending { it.total } // stable: equal totals keep their order
            if (g == "Resolution") tags = tags.filter { it.name in portrait } + tags.filter { it.name !in portrait }
            if (g == TYPE && !showWebApp) {
                tags = tags.filter { it.name !in Filters.HIDDEN_TYPES || draft.tags.containsKey(Filters.tagKey(g, it.name)) }
            }
            if (q.isNotEmpty()) {
                tags = tags.filter { TagFind.matches(g, it.name, q) }
                if (tags.isEmpty()) continue
            }
            val collapsible = q.isEmpty() && isLong && tags.size > Filters.COLLAPSED_COUNT
            val collapsed = collapsible && g !in expanded
            val shown = if (collapsed) {
                tags.filterIndexed { i, t -> i < Filters.COLLAPSED_COUNT || draft.tags.containsKey(Filters.tagKey(g, t.name)) }
            } else tags
            out += GroupModel(
                name = g,
                rows = shown.map { t ->
                    val key = Filters.tagKey(g, t.name)
                    TagRowModel(key, t.name, if (t.disabled) null else t.total, draft.tags[key], t.disabled)
                },
                selected = draft.tags.keys.count { Filters.splitKey(it).first == g },
                collapsibleCount = if (collapsible) tags.size else null,
                collapsed = collapsed,
                typeExtras = g == TYPE && q.isEmpty(),
                applicationNote = g == TYPE && q.isEmpty() && showWebApp && tags.any { it.disabled },
                sharedNote = g == "Asset Genre" && q.isEmpty() && all.any { it.sharedWith != null },
            )
        }
        return out
    }
}

/**
 * The filter sheet's working copy (filters.js `draft`): opened from the committed state,
 * edited freely, committed only by [apply]; [cancel] (closing the sheet, Back) throws it away.
 * Edits while closed are ignored, like the web app's guards for taps during the close animation.
 */
class FilterDraft(private val groups: Map<String, List<WorkshopTag>>? = DEFAULT_GROUPS) {
    private val _state = MutableStateFlow<FilterState?>(null)

    /** Null while the sheet is closed. */
    val state: StateFlow<FilterState?> = _state.asStateFlow()

    val isOpen: Boolean get() = _state.value != null

    fun open(committed: FilterState) {
        _state.value = committed
    }

    /** One tap on a tag row: off -> include -> exclude -> off. Disabled tags don't change. */
    fun cycle(key: String) {
        val d = _state.value ?: return
        val (g, t) = Filters.splitKey(key)
        if (groups != null && groups[g]?.firstOrNull { it.name == t }?.disabled != false) return
        _state.value = Filters.setTag(d, key, Filters.nextTriState(d.tags[key]))
    }

    fun setMatch(match: String) {
        val d = _state.value ?: return
        if (Filters.MATCH_MODES.none { it.value == match }) return
        _state.value = d.copy(match = match)
    }

    /** File size: at most [maxMb] MB, null for Any. Values outside [SizeFilter.MIN_MB]..[SizeFilter.MAX_MB] are ignored. */
    fun setMaxSize(maxMb: Int?) {
        val d = _state.value ?: return
        if (maxMb != null && maxMb !in SizeFilter.MIN_MB..SizeFilter.MAX_MB) return
        _state.value = d.copy(maxSizeMb = maxMb)
    }

    /** Sheet "Clear all": no tags, Per group, any size. Search text and sort stay (the bar's Clear all resets those too). */
    fun clearAll() {
        val d = _state.value ?: return
        _state.value = d.copy(tags = emptyMap(), prev = emptyMap(), match = "group", maxSizeMb = null)
    }

    /** Sheet "Defaults": the default tags, Per group, any size; search text and sort stay. */
    fun resetToDefaults() {
        val d = _state.value ?: return
        _state.value = d.copy(tags = Filters.DEFAULT_STATE.tags, prev = emptyMap(), match = "group", maxSizeMb = null)
    }

    /** Closes the sheet and returns the draft to commit (null if it was not open). */
    fun apply(): FilterState? {
        val d = _state.value ?: return null
        _state.value = null
        return d
    }

    fun cancel() {
        _state.value = null
    }
}
