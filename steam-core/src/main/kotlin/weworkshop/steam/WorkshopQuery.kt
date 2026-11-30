package weworkshop.steam

/** Sort orders of the browse screen and the QueryFiles query_type each maps to (we-browser SORTS). */
enum class WorkshopSort(val key: String, val queryType: Int) {
    /** RankedByTrend over [WorkshopQuery.days]; "all time" (days = null) is RankedByVote (0). */
    POPULAR("popular", 3),
    RECENT("recent", 1),
    SUBSCRIBED("subscribed", 9),
    TOP("top", 0),
    UPDATED("updated", 21),
    /** RankedByTextSearch; only meaningful with search text. */
    RELEVANCE("relevance", 12);

    companion object {
        fun of(key: String): WorkshopSort =
            entries.firstOrNull { it.key == key.lowercase() }
                ?: throw IllegalArgumentException("sort must be one of ${entries.joinToString { it.key }}")
    }
}

/** How included tags combine (we-browser MATCH_MODES). Excluded tags always drop items having any of them. */
enum class MatchMode(val key: String) {
    /** One taggroup per filter group: OR within a group, AND across groups. */
    GROUP("group"),
    /** One taggroup per tag: every included tag is required. */
    ALL("all"),
    /** One taggroup with every tag: any included tag matches. */
    ANY("any");

    companion object {
        fun of(key: String): MatchMode =
            entries.firstOrNull { it.key == key.lowercase() }
                ?: throw IllegalArgumentException("match must be one of ${entries.joinToString { it.key }}")
    }
}

/** An included tag together with the filter group it was picked from. */
data class GroupTag(val group: String, val tag: String)

/** Which item fields QueryFiles should fill (the `return_*` flags). Defaults are build_query's. */
data class ReturnFlags(
    val tags: Boolean = true,
    val voteData: Boolean = true,
    val shortDescription: Boolean = true,
    val previews: Boolean = true,
    val details: Boolean = false,
    val children: Boolean = false,
    val kvTags: Boolean = false,
)

/**
 * One Workshop search, ported from `build_query()` in we-browser's steam_api.py.
 * [params] turns it into the exact QueryFiles fields; the catalogue sends them over the CM
 * connection (or, later, as `input_json` to the Web API).
 *
 * [days] only applies to [WorkshopSort.POPULAR]: one of [TREND_DAYS], or null for "all time".
 */
data class WorkshopQuery(
    val text: String = "",
    val sort: WorkshopSort = WorkshopSort.POPULAR,
    val days: Int? = 7,
    val include: List<GroupTag> = emptyList(),
    val exclude: List<String> = emptyList(),
    val match: MatchMode = MatchMode.GROUP,
    val perPage: Int = DEFAULT_PER_PAGE,
    /** Ask only for the total (numperpage 0, totalonly). */
    val totalOnly: Boolean = false,
    val returns: ReturnFlags = ReturnFlags(),
    /** QueryFiles `language`; null leaves it unset (Steam's default, English). */
    val language: Int? = null,
) {
    /** The QueryFiles fields for the page at [cursor]. Throws IllegalArgumentException on invalid input. */
    fun params(cursor: String = FIRST_CURSOR): QueryFilesParams {
        var queryType = sort.queryType
        var trendDays: Int? = null
        if (sort == WorkshopSort.POPULAR) {
            if (days == null || days == 0) {
                queryType = WorkshopSort.TOP.queryType // "all time" = RankedByVote (notes section 3)
            } else {
                require(days in TREND_DAYS) { "days must be one of ${TREND_DAYS.joinToString()} or all" }
                trendDays = days
            }
        }

        val q = text.trim()
        val inc = include.map { GroupTag(it.group.trim(), it.tag.trim()) }.filter { it.tag.isNotEmpty() }
        val groups: List<List<String>> = when {
            inc.isEmpty() -> emptyList()
            match == MatchMode.GROUP -> inc.groupBy { it.group.lowercase() }
                .toSortedMap()
                .values
                .map { tags -> tags.map { it.tag }.toSortedSet().toList() }
            match == MatchMode.ALL -> inc.map { it.tag }.toSortedSet().map { listOf(it) }
            else -> listOf(inc.map { it.tag }.toSortedSet().toList())
        }
        val excluded = exclude.map { it.trim() }.filter { it.isNotEmpty() }.toSortedSet().toList()

        return QueryFilesParams(
            appId = APP_ID,
            queryType = queryType,
            cursor = cursor.ifEmpty { FIRST_CURSOR },
            numPerPage = if (totalOnly) 0 else perPage.coerceIn(1, MAX_PER_PAGE),
            totalOnly = totalOnly,
            days = trendDays,
            searchText = q.takeIf { it.isNotEmpty() }?.let { takeCodePoints(it, MAX_SEARCH_TEXT) },
            tagGroups = groups,
            excludedTags = excluded,
            returns = returns,
            language = language,
        )
    }

    companion object {
        const val APP_ID = 431960
        const val FIRST_CURSOR = "*"
        const val DEFAULT_PER_PAGE = 30
        const val MAX_PER_PAGE = 100
        const val MAX_SEARCH_TEXT = 200
        val TREND_DAYS = listOf(1, 7, 30, 90, 180, 365)

        /** Like Python's `s[:n]`: counts code points, so a surrogate pair is never cut in half. */
        internal fun takeCodePoints(s: String, n: Int): String =
            if (s.codePointCount(0, s.length) <= n) s else s.substring(0, s.offsetByCodePoints(0, n))
    }
}

/** The QueryFiles request fields, as plain data (tests compare these with build_query's output). */
data class QueryFilesParams(
    val appId: Int,
    val queryType: Int,
    val cursor: String,
    val numPerPage: Int,
    val totalOnly: Boolean,
    val days: Int?,
    val searchText: String?,
    /** Each inner list is one taggroup; an item must have at least one tag of every group. */
    val tagGroups: List<List<String>>,
    val excludedTags: List<String>,
    val returns: ReturnFlags,
    val language: Int?,
)
