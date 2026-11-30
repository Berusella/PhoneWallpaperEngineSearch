package io.github.berusella.wesearch.logic

import weworkshop.steam.WorkshopItem

/** The one menu that merges sort and time range (filters.js sortOptions / onSortChange). */
object SortMenu {
    data class Option(val value: String, val label: String)

    private val POPULAR_LABELS = mapOf(
        "1" to "Popular today", "7" to "Popular this week", "90" to "Popular, 3 months",
        "180" to "Popular, 6 months", "365" to "Popular this year", "all" to "Popular, all time",
    )

    /** "popular:7", "recent", ... */
    fun value(state: FilterState): String = if (state.sort == "popular") "popular:" + state.days else state.sort

    /** Menu entries; Best match only with a search text (or while it is the current sort). */
    fun options(hasQuery: Boolean, currentSort: String): List<Option> {
        val out = mutableListOf<Option>()
        for (s in Filters.SORTS) {
            if (s.needsQuery && !hasQuery && s.value != currentSort) continue
            if (s.value != "popular") {
                out += Option(s.value, s.label)
                continue
            }
            for (d in Filters.DAYS) {
                out += Option("popular:" + d.value, POPULAR_LABELS[d.value] ?: ("Popular, " + (d.short ?: d.label)))
            }
        }
        return out
    }

    /** The label of the current choice, as the menu button shows it. */
    fun label(state: FilterState): String =
        options(true, state.sort).firstOrNull { it.value == value(state) }?.label ?: Filters.sortLabel(state)

    /** Applies a menu value to [state]. */
    fun apply(state: FilterState, value: String): FilterState =
        if (value.startsWith("popular:")) state.copy(sort = "popular", days = value.removePrefix("popular:"))
        else state.copy(sort = value)
}

/**
 * One loaded page's end in the result list, for [ResultsLogic.trimForCache]. [hidden] counts
 * the items the size limit left out up to this page (all pages so far, not just this one).
 */
data class PageMark(val end: Int, val cursor: String?, val hasMore: Boolean, val hidden: Int = 0)

data class Trimmed(val items: List<WorkshopItem>, val cursor: String?, val hasMore: Boolean, val hidden: Int = 0)

object ResultsLogic {
    /** Results kept in the on-disk cache (CACHE_MAX_ITEMS). */
    const val CACHE_MAX_ITEMS = 150

    /** Items whose id is not in [seenIds], also de-duplicated within the batch; id 0 is dropped. */
    fun dedupeItems(seenIds: Set<Long>, items: List<WorkshopItem>): List<WorkshopItem> {
        val local = HashSet<Long>()
        return items.filter { it.id != 0L && it.id !in seenIds && local.add(it.id) }
    }

    /**
     * Keeps at most [max] items, cutting at a page boundary so the stored cursor still points
     * right after the last kept item. No boundary fits: the first [max] items, no cursor.
     */
    fun trimForCache(items: List<WorkshopItem>, pages: List<PageMark>, max: Int = CACHE_MAX_ITEMS): Trimmed {
        val last = pages.lastOrNull()
        if (items.size <= max) return Trimmed(items.toList(), last?.cursor, last?.hasMore ?: false, last?.hidden ?: 0)
        val cut = pages.lastOrNull { it.end <= max } ?: return Trimmed(items.take(max), null, false, 0)
        return Trimmed(items.take(cut.end), cut.cursor, cut.hasMore, cut.hidden)
    }
}
