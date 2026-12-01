package io.github.berusella.wesearch.steam

import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.PageMark
import io.github.berusella.wesearch.logic.ResultsLogic
import io.github.berusella.wesearch.logic.SizeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import weworkshop.steam.Page
import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopQuery

/** What the Browse grid shows. */
data class BrowseResults(
    /** queryKey of what is on screen. */
    val key: String = "",
    val items: List<WorkshopItem> = emptyList(),
    val total: Long? = null,
    val hasMore: Boolean = false,
    /** A page request is in flight (first page when [items] is empty, else the next one). */
    val loading: Boolean = false,
    /** The last request failed (plain words); Retry clears it. */
    val error: String? = null,
    /** Pull-to-refresh is running. */
    val refreshing: Boolean = false,
    /** Showing the results saved on disk, not yet confirmed by Steam. */
    val restored: Boolean = false,
    /** The size limit of what is on screen (MB), null for none; [total] doesn't account for it. */
    val maxSizeMb: Double? = null,
    /** Items the size limit left out so far (de-duplicated). */
    val hidden: Int = 0,
    /**
     * The last load asked Steam for [ResultsPager.MAX_EXTRA_PAGES] extra pages and still
     * couldn't fill a page under the size limit: scrolling doesn't load more until the user
     * asks ([ResultsPager.continueLoading]).
     */
    val paused: Boolean = false,
)

/**
 * Infinite scroll over [CatalogRepository], ported from grid.js: one request at a time; a
 * generation counter drops answers for a query that is no longer on screen (and the request
 * itself is cancelled); de-duplicated ids; has_more trusted over the total, with a safety stop
 * after 3 pages that add nothing new. Page boundaries are kept for the trimmed disk cache.
 *
 * The size limit ([FilterState.maxSizeMb]) is applied here, because Steam can't filter by
 * size: each Steam page ([Filters.LIMITED_PER_PAGE] items under a limit) is split into shown
 * and hidden items. One load (first page or a load-more) keeps asking for the next Steam page
 * until it has added [perPage] shown items, Steam has no more, or it has asked for
 * [MAX_EXTRA_PAGES] pages beyond the first; then it stops with [BrowseResults.paused] (the
 * grid offers Load more) so an all-too-big catalogue never loops. Every Steam page
 * gets its own page mark, so the cursor always points right after what was looked at.
 *
 * Call from one thread (the main thread in the app); requests run on the repository's IO
 * dispatcher.
 */
class ResultsPager(
    private val scope: CoroutineScope,
    private val repo: CatalogRepository,
    private val perPage: Int = Filters.PER_PAGE,
    private val describeError: (Throwable) -> String = { SteamConnection.describe(it) },
    /** Called after the result set changed (save the disk cache soon). */
    private val onChanged: () -> Unit = {},
) {
    private val _state = MutableStateFlow(BrowseResults(loading = true))
    val state: StateFlow<BrowseResults> = _state.asStateFlow()

    private var gen = 0
    private var job: Job? = null
    private var filter: FilterState = Filters.DEFAULT_STATE
    private var query: WorkshopQuery? = null
    /** The Steam query's identity (no size limit): the page cache key. */
    private var steamKey: String = ""
    private var maxMb: Double? = null
    /** Ids the size limit left out, so a duplicate on a later page isn't counted twice. */
    private val hiddenIds = HashSet<Long>()
    private var cursor: String? = WorkshopQuery.FIRST_CURSOR
    private val pages = mutableListOf<PageMark>()
    private var noNewStreak = 0

    val currentFilter: FilterState get() = filter

    /** Shows [f]'s results: nothing to do if they are already on screen, else a new first page. */
    fun show(f: FilterState, force: Boolean = false) {
        val key = Filters.queryKey(f)
        filter = f
        val s = _state.value
        if (!force && key == s.key && (s.items.isNotEmpty() || s.loading)) return
        reset(f, key)
        loadNext()
    }

    private fun reset(f: FilterState, key: String) {
        gen++
        job?.cancel()
        job = null
        filter = f
        // Under a size limit Steam pages hold 100 items (most of them may be too big); the
        // load still stops once [perPage] items are on screen.
        query = Filters.toWorkshopQuery(f, if (f.maxSizeMb != null) Filters.LIMITED_PER_PAGE else perPage)
        steamKey = Filters.steamKey(f)
        maxMb = f.maxSizeMb
        hiddenIds.clear()
        cursor = WorkshopQuery.FIRST_CURSOR
        pages.clear()
        noNewStreak = 0
        _state.value = BrowseResults(key = key, hasMore = true, maxSizeMb = maxMb)
    }

    /** Puts a saved result set on screen (cold start). False if it doesn't belong to [f]. */
    fun restore(cache: CachedResults, f: FilterState): Boolean {
        val key = Filters.queryKey(f)
        if (cache.key != key || cache.items.isEmpty()) return false
        reset(f, key)
        val items = ResultsLogic.dedupeItems(emptySet(), cache.items.map { it.toItem() })
        cursor = cache.cursor
        val more = cache.hasMore && cache.cursor != null
        val hidden = cache.hidden.coerceAtLeast(0)
        pages += PageMark(items.size, cursor, more, hidden)
        _state.value = BrowseResults(
            key = key, items = items, total = cache.total, hasMore = more, restored = true, maxSizeMb = maxMb, hidden = hidden,
        )
        return true
    }

    /** The next page, if there is one and nothing is loading, failed or paused at the size cap. */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.refreshing || !s.hasMore || s.error != null || s.paused) return
        loadNext()
    }

    /** "Load more" after a load stopped at the size cap: the next round of Steam pages. */
    fun continueLoading() {
        val s = _state.value
        if (!s.paused || s.loading || s.refreshing || !s.hasMore) return
        _state.value = s.copy(paused = false)
        loadNext()
    }

    /**
     * One load: Steam pages until [perPage] items are shown under the size limit (one page without
     * a limit). [requested] and [alreadyShown] count a first page that was applied before (a
     * refresh), so the whole load still asks for at most 1 + [MAX_EXTRA_PAGES] pages.
     */
    private fun loadNext(requested: Int = 0, alreadyShown: Int = 0) {
        val q = query ?: return
        val first = cursor ?: return
        val myGen = gen
        val key = steamKey
        _state.value = _state.value.copy(loading = true, error = null, paused = false)
        job = scope.launch {
            var c = first
            try {
                var requests = requested
                var shown = alreadyShown
                var paused = false
                while (true) {
                    val page = repo.page(q, key, c)
                    if (myGen != gen) return@launch
                    requests++
                    shown += append(page)
                    val next = cursor
                    // Without a size limit one Steam page is one load, as before.
                    if (maxMb == null || shown >= perPage || !_state.value.hasMore || next == null) break
                    if (requests > MAX_EXTRA_PAGES) {
                        paused = true
                        break
                    }
                    c = next
                }
                _state.value = _state.value.copy(loading = false, paused = paused)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myGen != gen) return@launch
                val error = describeError(e)
                // Offline on the first page: the results saved on disk for this same query, if
                // any, instead of an error screen (they show with the error, and Retry refreshes).
                if (_state.value.items.isEmpty() && c == WorkshopQuery.FIRST_CURSOR) {
                    val saved = try {
                        repo.loadResults()
                    } catch (x: Exception) {
                        null
                    }
                    if (myGen == gen && saved != null && restore(saved, filter)) {
                        _state.value = _state.value.copy(error = error)
                        return@launch
                    }
                }
                _state.value = _state.value.copy(loading = false, error = error)
            }
        }
    }

    /**
     * Adds a Steam page's new items: those under the size limit to the list, the rest to the
     * hidden count. Leaves [BrowseResults.loading] as it is (the load may go on). Returns how
     * many items were added to the list.
     */
    private fun append(page: Page): Int {
        val s = _state.value
        val seen = s.items.mapTo(HashSet()) { it.id }.apply { addAll(hiddenIds) }
        val fresh = ResultsLogic.dedupeItems(seen, page.items)
        noNewStreak = if (fresh.isEmpty()) noNewStreak + 1 else 0
        val more = page.hasMore && noNewStreak < MAX_EMPTY_PAGES
        cursor = page.nextCursor
        val (shown, larger) = fresh.partition { SizeFilter.keeps(it, maxMb) }
        larger.forEach { hiddenIds += it.id }
        val items = s.items + shown
        val hidden = s.hidden + larger.size
        pages += PageMark(items.size, cursor, more, hidden)
        _state.value = s.copy(items = items, total = page.total, hasMore = more, error = null, hidden = hidden)
        onChanged()
        return shown.size
    }

    /** Retry after an error: the failed page again, or the quiet refresh of restored results. */
    fun retry() {
        val s = _state.value
        when {
            s.restored -> refreshQuietly { true }
            s.items.isEmpty() -> {
                reset(filter, s.key)
                loadNext()
            }
            else -> {
                _state.value = s.copy(error = null)
                loadNext()
            }
        }
    }

    /**
     * After a restore: asks Steam for page 1 again. Same first items: the saved grid stays (with
     * the new total). Different and [nearTop]: the fresh page replaces it. Otherwise the saved
     * grid stays so nothing jumps under the user's finger. A failure leaves the saved grid
     * with an error (offline with cached results).
     */
    fun refreshQuietly(nearTop: () -> Boolean) {
        val q = query ?: return
        val myGen = gen
        val key = steamKey
        job?.cancel()
        _state.value = _state.value.copy(refreshing = true, loading = false, error = null)
        job = scope.launch {
            try {
                val page = repo.page(q, key, WorkshopQuery.FIRST_CURSOR, fresh = true)
                if (myGen != gen) return@launch
                val s = _state.value
                val visible = page.items.filter { SizeFilter.keeps(it, maxMb) }
                val sameStart = if (maxMb == null) {
                    visible.take(6).map { it.id } == s.items.take(6).map { it.id }
                } else {
                    // Under a size limit one Steam page may show only a few items (or none):
                    // compare what it has, so the saved, longer grid isn't cut to one page.
                    val n = minOf(6, visible.size)
                    visible.take(n).map { it.id } == s.items.take(n).map { it.id }
                }
                if (sameStart && s.items.size >= visible.size) {
                    _state.value = s.copy(total = page.total, refreshing = false, restored = false)
                } else if (nearTop()) {
                    applyFresh(page)
                } else {
                    _state.value = s.copy(total = page.total, refreshing = false, restored = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myGen != gen) return@launch
                _state.value = _state.value.copy(refreshing = false, error = describeError(e))
            }
        }
    }

    /** Pull-to-refresh: page 1 straight from Steam; on success it replaces the list. */
    fun refresh() {
        val q = query ?: return
        val myGen = gen
        val key = steamKey
        job?.cancel()
        _state.value = _state.value.copy(refreshing = true, loading = false, error = null)
        job = scope.launch {
            try {
                val page = repo.page(q, key, WorkshopQuery.FIRST_CURSOR, fresh = true)
                if (myGen != gen) return@launch
                applyFresh(page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myGen != gen) return@launch
                _state.value = _state.value.copy(refreshing = false, error = describeError(e))
            }
        }
    }

    private fun applyFresh(page: Page) {
        gen++
        val (items, larger) = ResultsLogic.dedupeItems(emptySet(), page.items).partition { SizeFilter.keeps(it, maxMb) }
        hiddenIds.clear()
        larger.forEach { hiddenIds += it.id }
        cursor = page.nextCursor
        noNewStreak = 0
        pages.clear()
        pages += PageMark(items.size, cursor, page.hasMore, larger.size)
        _state.value = BrowseResults(
            key = _state.value.key, items = items, total = page.total, hasMore = page.hasMore, maxSizeMb = maxMb, hidden = larger.size,
        )
        onChanged()
        // Under a size limit the first page may show fewer than a screen (or nothing): go on like
        // a first load, so the grid fills or ends paused with Load more, never on the skeleton.
        if (maxMb != null && items.size < perPage && page.hasMore && cursor != null) {
            loadNext(requested = 1, alreadyShown = items.size)
        }
    }

    /** The current result set, trimmed for the disk cache; null when there is nothing to keep. */
    fun snapshot(firstVisible: Int, now: Long): CachedResults? {
        val s = _state.value
        if (s.items.isEmpty() || s.key.isEmpty()) return null
        val t = ResultsLogic.trimForCache(s.items, pages, ResultsLogic.CACHE_MAX_ITEMS)
        val first = pages.firstOrNull()
        return CachedResults(
            key = s.key, savedAt = now, total = s.total, cursor = t.cursor, hasMore = t.hasMore,
            firstVisible = firstVisible.coerceIn(0, maxOf(0, t.items.size - 1)),
            items = t.items.map { CachedItem.of(it) },
            firstPage = first?.let { CachedPageMark(minOf(it.end, t.items.size), it.cursor, it.hasMore) },
            hidden = t.hidden,
        )
    }

    companion object {
        /** grid.js: stop after this many pages in a row without new items. */
        const val MAX_EMPTY_PAGES = 3

        /** Under a size limit, one load asks Steam for at most this many pages after its first. */
        const val MAX_EXTRA_PAGES = 5
    }
}
