package io.github.berusella.wesearch.logic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import weworkshop.steam.GroupTag
import weworkshop.steam.MatchMode
import weworkshop.steam.WorkshopQuery
import weworkshop.steam.WorkshopSort
import weworkshop.steam.WorkshopTag
import weworkshop.steam.WorkshopTags
import java.net.URLEncoder

/** A tag's state in a filter: included or excluded. A missing key means off. */
@Serializable
enum class TagValue {
    @SerialName("inc") INC,
    @SerialName("exc") EXC,
}

/**
 * The browse filter, ported from `WE.logic` in we-browser's core.js (same shape, same rules).
 *
 * [sort], [days] and [match] keep the web app's string values ("popular", "7", "all",
 * "group", ...) so saved states and presets stay interchangeable with the web app.
 * [tags] keys are "Group:Tag", so "Genre:Anime" and "Asset Genre:Anime" stay separate.
 * [prev] remembers what a quick toggle replaced in its group, so turning it off restores
 * it; it never affects the query. [maxSizeMb] is the app's own addition (the web app has no
 * size filter and ignores the key): the largest file size shown, in MB of 1,000,000 bytes
 * (as tiles print sizes), decimals allowed (0.5); null is no limit. Steam can't filter by size, so [SizeFilter] applies it
 * to each page as it arrives.
 */
@Serializable
data class FilterState(
    val q: String = "",
    val sort: String = Filters.DEFAULT_SORT,
    val days: String = Filters.DEFAULT_DAYS,
    val match: String = "group",
    val tags: Map<String, TagValue> = emptyMap(),
    val prev: Map<String, Map<String, TagValue>> = emptyMap(),
    val maxSizeMb: Double? = null,
)

/** A sort option of the web app's SORTS table. */
data class SortOption(val value: String, val label: String, val needsQuery: Boolean = false)

/** A time range for sort=popular (DAYS). */
data class DaysOption(val value: String, val label: String, val short: String? = null)

data class MatchOption(val value: String, val label: String, val help: String)

/** Pure filter-state functions (core.js `WE.logic`). Nothing here touches Android or the network. */
object Filters {
    const val DEFAULT_SORT = "popular"
    const val DEFAULT_DAYS = "7"
    const val PER_PAGE = 30

    /**
     * Steam page size under a size limit: most items of a small limit are larger, so each
     * request brings 100 (the most the CM connection was measured with, 50 to 80 KB a page).
     */
    const val LIMITED_PER_PAGE = 100
    const val MAX_QUERY = 200

    val SORTS = listOf(
        SortOption("popular", "Most popular"),
        SortOption("recent", "Most recent"),
        SortOption("subscribed", "Most subscribed"),
        SortOption("top", "Top rated"),
        SortOption("updated", "Last updated"),
        SortOption("relevance", "Best match", needsQuery = true),
    )

    /** "all" is sent as the same Steam query as Top rated (Steam has no all-time trend). */
    val DAYS = listOf(
        DaysOption("1", "Today"),
        DaysOption("7", "This week"),
        DaysOption("90", "3 months"),
        DaysOption("180", "6 months"),
        DaysOption("365", "This year"),
        DaysOption("all", "All time (= Top rated)", short = "All time"),
    )

    val MATCH_MODES = listOf(
        MatchOption("group", "Per group", "Any tag within a group, and every group must match. Usually what you want."),
        MatchOption("all", "All tags", "Items need every included tag, so two Types at once give nothing."),
        MatchOption("any", "Any tag", "Items need at least one of the included tags."),
    )

    val GROUP_ORDER = listOf(
        "Type", "Age Rating", "Genre", "Resolution", "Category",
        "Asset Type", "Asset Genre", "Script Type", "Miscellaneous",
    )

    /** The sheet shows these groups first (filters.js DISPLAY_FIRST); the rest keep GROUP_ORDER. */
    val DISPLAY_FIRST = listOf("Type", "Age Rating", "Resolution")

    /** Groups collapsed to [COLLAPSED_COUNT] rows until "Show all", most used tags first. */
    val LONG_GROUPS = listOf("Genre", "Resolution")
    const val COLLAPSED_COUNT = 8

    /** Types behind the "Show Web and Application types" switch. */
    val HIDDEN_TYPES = listOf("Web", "Application")

    /** The default tags before Scene support was confirmed; see [migrateSavedState]. */
    val OLD_DEFAULT_TAGS = mapOf("Type:Video" to "inc", "Age Rating:Everyone" to "inc")

    fun displayOrder(): List<String> = DISPLAY_FIRST + GROUP_ORDER.filter { it !in DISPLAY_FIRST }

    private val SORT_VALUES = SORTS.map { it.value }
    private val DAY_VALUES = DAYS.map { it.value }
    private val MATCH_VALUES = MATCH_MODES.map { it.value }

    /** The Wallpaper Engine Android app plays Video wallpapers, and Scene ones once converted (the app converts them). */
    val DEFAULT_STATE = FilterState(
        tags = linkedMapOf("Type:Scene" to TagValue.INC, "Type:Video" to TagValue.INC, "Age Rating:Everyone" to TagValue.INC),
    )

    fun defaultState(): FilterState = DEFAULT_STATE

    fun emptyState(): FilterState = DEFAULT_STATE.copy(tags = emptyMap(), prev = emptyMap())

    fun tagKey(group: String, tag: String): String = "$group:$tag"

    /** "Asset Genre:Anime" -> ("Asset Genre", "Anime"), split on the FIRST colon. */
    fun splitKey(key: String): Pair<String, String> {
        val i = key.indexOf(':')
        return if (i < 0) "" to key else key.substring(0, i) to key.substring(i + 1)
    }

    /** Tri-state cycle: off -> inc -> exc -> off (null is off). */
    fun nextTriState(cur: TagValue?): TagValue? = when (cur) {
        TagValue.INC -> TagValue.EXC
        TagValue.EXC -> null
        null -> TagValue.INC
    }

    /** A copy of [state] with tag [key] set to [value] (null = off). */
    fun setTag(state: FilterState, key: String, value: TagValue?): FilterState {
        val tags = LinkedHashMap(state.tags)
        if (value == null) tags.remove(key) else tags[key] = value
        return state.copy(tags = tags)
    }

    /** Fixes states that can't be expressed: relevance needs a search text. */
    fun normalizeState(state: FilterState): FilterState =
        if (state.sort == "relevance" && state.q.isBlank()) state.copy(sort = DEFAULT_STATE.sort) else state

    /**
     * Turns anything decoded from storage into a valid state. With [groups], unknown or
     * disabled tags are dropped. Raw input is a [RawFilterState] (every field optional), the
     * Kotlin counterpart of "any JSON".
     */
    fun sanitizeState(raw: RawFilterState?, groups: Map<String, List<WorkshopTag>>? = null): FilterState {
        if (raw == null) return defaultState()
        var q = ""
        var sort = DEFAULT_STATE.sort
        var days = DEFAULT_STATE.days
        var match = DEFAULT_STATE.match
        raw.q?.let { q = takeChars(it, MAX_QUERY) }
        raw.sort?.takeIf { it in SORT_VALUES }?.let { sort = it }
        raw.days?.takeIf { it in DAY_VALUES }?.let { days = it }
        raw.match?.takeIf { it in MATCH_VALUES }?.let { match = it }
        val tags = LinkedHashMap<String, TagValue>()
        raw.tags?.forEach { (k, v) ->
            val value = parseValue(v) ?: return@forEach
            val (g, t) = splitKey(k)
            if (g.isEmpty() || t.isEmpty()) return@forEach
            if (groups != null && !known(groups, g, t)) return@forEach
            tags[k] = value
        }
        val prev = LinkedHashMap<String, Map<String, TagValue>>()
        raw.prev?.let { rp ->
            for (g in QuickToggles.QUICK_GROUPS) {
                val m = rp[g] ?: continue
                val out = LinkedHashMap<String, TagValue>()
                for ((k, v) in m) {
                    val value = parseValue(v) ?: continue
                    if (splitKey(k).first != g) continue
                    if (groups != null && !known(groups, g, splitKey(k).second)) continue
                    out[k] = value
                }
                if (out.isNotEmpty()) prev[g] = out
            }
        }
        val maxSizeMb = SizeFilter.clean(raw.maxSizeMb)
        return normalizeState(FilterState(q, sort, days, match, tags, prev, maxSizeMb))
    }

    private fun known(groups: Map<String, List<WorkshopTag>>, group: String, tag: String): Boolean {
        val info = groups[group]?.firstOrNull { it.name == tag } ?: return false
        return !info.disabled
    }

    private fun parseValue(v: String?): TagValue? = when (v) {
        "inc" -> TagValue.INC
        "exc" -> TagValue.EXC
        else -> null
    }

    /** Like JS `s.slice(0, n)`: counts UTF-16 units (the web app does the same). */
    private fun takeChars(s: String, n: Int) = if (s.length <= n) s else s.substring(0, n)

    /** Keys of tags with [value], sorted for stable output. */
    fun tagsWith(state: FilterState, value: TagValue): List<String> =
        state.tags.filterValues { it == value }.keys.sorted()

    /** {key: value} of the tags in [group], in insertion order. */
    fun groupMap(state: FilterState, group: String): Map<String, TagValue> =
        state.tags.filterKeys { splitKey(it).first == group }

    fun countTags(state: FilterState): Int = state.tags.size

    /**
     * Tags that differ from the defaults: added, removed or flipped (the web app's Filters
     * badge after its review fix), so the untouched default state counts 0.
     */
    fun changedFromDefaults(state: FilterState): Int {
        val def = DEFAULT_STATE.tags
        return (def.keys + state.tags.keys).count { def[it] != state.tags[it] } + (if (state.maxSizeMb != null) 1 else 0)
    }

    /**
     * core.js migrateSavedState: a saved state whose tags are exactly the old default
     * (Type:Video + Age Rating:Everyone) gets the new default tags; anything else is returned
     * untouched. Applied once, to state saved in an older shape.
     */
    fun migrateSavedState(raw: RawFilterState?): RawFilterState? {
        val tags = raw?.tags ?: return raw
        if (tags.size != OLD_DEFAULT_TAGS.size || !OLD_DEFAULT_TAGS.all { (k, v) -> tags[k] == v }) return raw
        return raw.copy(tags = DEFAULT_STATE.tags.mapValues { if (it.value == TagValue.INC) "inc" else "exc" })
    }

    fun isDefaultSort(state: FilterState): Boolean = state.sort == DEFAULT_STATE.sort && state.days == DEFAULT_STATE.days

    /** "Popular: This week", "Top rated" (core.js sortLabel). */
    fun sortLabel(state: FilterState): String {
        val s = SORTS.firstOrNull { it.value == state.sort }
        if (state.sort != "popular") return s?.label ?: state.sort
        val d = DAYS.firstOrNull { it.value == state.days }
        return "Popular: " + (d?.let { it.short ?: it.label } ?: state.days)
    }

    /**
     * The web app's /api/search query string for [state] (buildSearchParams): included tags
     * as "Group:Tag", excluded tags as plain names (de-duplicated), match only when it matters,
     * days only for popular. Deterministic, so [queryKey] uses it as the cache key.
     */
    fun buildSearchParams(state: FilterState, cursor: String, perPage: Int = PER_PAGE): String {
        val p = mutableListOf<Pair<String, String>>()
        val q = state.q.trim()
        if (q.isNotEmpty()) p += "q" to q
        p += "sort" to state.sort
        if (state.sort == "popular") p += "days" to state.days
        val inc = tagsWith(state, TagValue.INC)
        val exc = tagsWith(state, TagValue.EXC).map { splitKey(it).second }.distinct()
        inc.forEach { p += "inc" to it }
        exc.forEach { p += "exc" to it }
        if (inc.isNotEmpty() && state.match != "group") p += "match" to state.match
        p += "per_page" to perPage.toString()
        p += "cursor" to cursor.ifEmpty { "*" }
        return p.joinToString("&") { (k, v) -> formEncode(k) + "=" + formEncode(v) }
    }

    /**
     * Identity of a result set (everything except the cursor): the Steam query plus the size
     * limit, so the saved results only come back for the same search with the same limit.
     */
    fun queryKey(state: FilterState): String =
        buildSearchParams(state, "*", PER_PAGE) + (state.maxSizeMb?.let { "&max_mb=" + SizeFilter.number(it) } ?: "")

    /** Steam's page size for [state]: [LIMITED_PER_PAGE] under a size limit. */
    fun steamPerPage(state: FilterState): Int = if (state.maxSizeMb != null) LIMITED_PER_PAGE else PER_PAGE

    /**
     * Identity of the Steam query alone (the page cache key): the same for every size limit,
     * so changing the limit reuses the pages already fetched.
     */
    fun steamKey(state: FilterState): String = buildSearchParams(state, "*", steamPerPage(state))

    /** application/x-www-form-urlencoded, as URLSearchParams.toString() writes it. */
    private fun formEncode(s: String): String = URLEncoder.encode(s, Charsets.UTF_8.name())

    /**
     * The Steam query for [state] (steam_api.build_query's inputs): included tags keep their
     * group, excluded tags are plain names, "all" days means no trend window.
     */
    fun toWorkshopQuery(state: FilterState, perPage: Int = PER_PAGE): WorkshopQuery {
        val inc = tagsWith(state, TagValue.INC).map { splitKey(it).let { (g, t) -> GroupTag(g, t) } }
        val exc = tagsWith(state, TagValue.EXC).map { splitKey(it).second }.distinct()
        val days = if (state.days == "all") null else state.days.toIntOrNull()
        return WorkshopQuery(
            text = state.q,
            sort = WorkshopSort.of(state.sort),
            days = days,
            include = inc,
            exclude = exc,
            match = MatchMode.of(state.match),
            perPage = perPage,
        )
    }
}

/** A filter state as decoded from storage, before [Filters.sanitizeState]: every field may be missing or wrong. */
@Serializable
data class RawFilterState(
    val q: String? = null,
    val sort: String? = null,
    val days: String? = null,
    val match: String? = null,
    val tags: Map<String, String>? = null,
    val prev: Map<String, Map<String, String>>? = null,
    /** Missing in the web app's files and in files from before the size filter: no limit. */
    val maxSizeMb: Double? = null,
) {
    companion object {
        fun of(s: FilterState) = RawFilterState(
            q = s.q, sort = s.sort, days = s.days, match = s.match,
            tags = s.tags.mapValues { it.value.wire },
            prev = s.prev.mapValues { (_, m) -> m.mapValues { it.value.wire } },
            maxSizeMb = s.maxSizeMb,
        )

        private val TagValue.wire get() = if (this == TagValue.INC) "inc" else "exc"
    }
}

/** The groups the sanitizer and quick toggles check against: the hand-built tag list in steam-core. */
val DEFAULT_GROUPS: Map<String, List<WorkshopTag>> get() = WorkshopTags.GROUPS
