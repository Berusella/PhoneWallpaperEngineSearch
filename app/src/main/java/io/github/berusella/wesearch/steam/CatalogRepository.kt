package io.github.berusella.wesearch.steam

import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.logic.RawFilterState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import weworkshop.steam.Page
import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopQuery

/**
 * Workshop pages for Browse. In front of Steam sits an in-memory cache (5 minutes, like
 * steam_api.py's search cache) keyed by the normalised query and cursor, so going back and
 * forth between filters doesn't ask Steam again. The last result set is also kept on disk,
 * trimmed to 150 items ([CachedResults]), for an instant grid on a cold start.
 *
 * [source] does the actual request; in the app it is `connection.withSession(false) { it.catalog.query(q, c) }`.
 */
class CatalogRepository(
    private val source: suspend (WorkshopQuery, String) -> Page,
    private val resultsStore: JsonStore<CachedResults>? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = SEARCH_TTL_MS,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val log: (String) -> Unit = {},
) {
    private class Entry(val page: Page, val at: Long)

    private val memory = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_ENTRIES
    }

    /** Requests sent to Steam (cache misses); for tests and the log. */
    @Volatile var requests = 0
        private set

    /**
     * The page at [cursor] for [query] ([key] is its queryKey). From memory when younger than
     * the TTL, unless [fresh]. Runs off the main thread.
     */
    suspend fun page(query: WorkshopQuery, key: String, cursor: String, fresh: Boolean = false): Page {
        val k = "$key|$cursor"
        if (!fresh) {
            synchronized(memory) {
                memory[k]?.let { if (clock() - it.at < ttlMs) return it.page else memory.remove(k) }
            }
        }
        return withContext(io) {
            requests++
            val start = System.nanoTime()
            val p = source(query, cursor)
            val ms = (System.nanoTime() - start) / 1_000_000
            synchronized(memory) { memory[k] = Entry(p, clock()) }
            log(
                "Query ${describe(query)}, ${if (cursor == WorkshopQuery.FIRST_CURSOR) "page 1" else "next page"}: " +
                    "${p.items.size} items of ${p.total}, ${if (p.hasMore) "more" else "end"}, $ms ms",
            )
            p
        }
    }

    fun clearMemory() = synchronized(memory) { memory.clear() }

    /** The saved result set, if any, not older than a week. */
    suspend fun loadResults(): CachedResults? = withContext(io) {
        resultsStore?.read()?.takeIf {
            it.v == CachedResults.VERSION && it.items.isNotEmpty() && clock() - it.savedAt in 0..MAX_CACHE_AGE_MS
        }
    }

    /** Saves [r]; if it is unexpectedly big, only its first page (and that page's cursor). */
    suspend fun saveResults(r: CachedResults) = withContext(io) {
        val store = resultsStore ?: return@withContext
        val size = JsonStore.JSON.encodeToString(CachedResults.serializer(), r).length
        val out = if (size > MAX_CACHE_CHARS && r.firstPage != null) {
            r.copy(items = r.items.take(r.firstPage.end), cursor = r.firstPage.cursor, hasMore = r.firstPage.hasMore, firstVisible = 0)
        } else r
        try {
            store.write(out)
        } catch (e: Exception) {
            log("Could not save the results cache: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val SEARCH_TTL_MS = 5 * 60 * 1000L
        const val MAX_ENTRIES = 64
        const val MAX_CACHE_AGE_MS = 7 * 24 * 3600 * 1000L
        const val MAX_CACHE_CHARS = 400_000

        /** A query for the log: sort, days, tag counts and the search text's length only (no text). */
        fun describe(q: WorkshopQuery): String = buildString {
            append(q.sort.key)
            if (q.sort == weworkshop.steam.WorkshopSort.POPULAR) append(" ").append(q.days?.let { "${it}d" } ?: "all")
            append(", ${q.include.size} inc, ${q.exclude.size} exc")
            if (q.text.isNotBlank()) append(", text ${q.text.trim().length} chars")
        }
    }
}

/** The on-disk result set (results-cache.json), grid.js saveCache's payload in Kotlin. */
@Serializable
data class CachedResults(
    val v: Int = VERSION,
    val key: String,
    val savedAt: Long,
    val total: Long? = null,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    /** Index of the first visible tile, to restore the scroll position. */
    val firstVisible: Int = 0,
    /**
     * Stage 2 kept the committed filter here; filters.json holds it now. Read once from an old
     * file to carry the user's filter over, never written. [key] alone ties the results to a filter.
     */
    val filter: RawFilterState? = null,
    val items: List<CachedItem> = emptyList(),
    /** End of the first page, so an oversized cache can fall back to it. */
    val firstPage: CachedPageMark? = null,
) {
    companion object {
        const val VERSION = 1
    }
}

@Serializable
data class CachedPageMark(val end: Int, val cursor: String?, val hasMore: Boolean)

/** The fields a tile needs (grid.js CACHE_FIELDS). */
@Serializable
data class CachedItem(
    val id: Long,
    val title: String = "",
    val previewUrl: String = "",
    val type: String? = null,
    val ageRating: String? = null,
    val category: String? = null,
    val score: Float? = null,
    val votesUp: Long? = null,
    val votesDown: Long? = null,
    val subscriptions: Long = 0,
    val tags: List<String> = emptyList(),
    val fileSize: Long = 0,
) {
    fun toItem() = WorkshopItem(
        id = id, title = title, previewUrl = previewUrl, type = type, ageRating = ageRating, category = category,
        tags = tags, fileSize = fileSize, subscriptions = subscriptions, lifetimeSubscriptions = subscriptions,
        favorited = 0, views = 0, score = score, votesUp = votesUp, votesDown = votesDown,
        timeCreated = 0, timeUpdated = 0, creatorId = 0, creatorName = null, shortDescription = "",
    )

    companion object {
        fun of(i: WorkshopItem) = CachedItem(
            id = i.id, title = i.title, previewUrl = i.previewUrl, type = i.type, ageRating = i.ageRating,
            category = i.category, score = i.score, votesUp = i.votesUp, votesDown = i.votesDown,
            subscriptions = i.subscriptions, tags = i.tags, fileSize = i.fileSize,
        )
    }
}
