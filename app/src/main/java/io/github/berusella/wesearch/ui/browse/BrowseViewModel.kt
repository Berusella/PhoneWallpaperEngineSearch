package io.github.berusella.wesearch.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.berusella.wesearch.logic.DEFAULT_GROUPS
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.SortMenu
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.CatalogRepository
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.ResultsPager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Browse: the committed filter, the search field's text, and the results ([ResultsPager]).
 * Survives tab switches and the detail screen (the activity handles rotation itself).
 */
class BrowseViewModel(
    private val catalog: CatalogRepository,
    val link: StateFlow<LinkState>,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _filter = MutableStateFlow(Filters.DEFAULT_STATE)
    val filter: StateFlow<FilterState> = _filter.asStateFlow()

    /** What the search field shows; committed to the filter after a pause or the IME action. */
    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search.asStateFlow()

    private val pager = ResultsPager(viewModelScope, catalog, onChanged = ::saveSoon)
    val results: StateFlow<BrowseResults> = pager.state

    /** One-shot: the grid scrolls here after a cold-start restore. */
    private val _restoreScroll = MutableStateFlow<Int?>(null)
    val restoreScroll: StateFlow<Int?> = _restoreScroll.asStateFlow()

    /** Counts committed changes of the query; the grid scrolls to the top on each. */
    private val _queryGeneration = MutableStateFlow(0)
    val queryGeneration: StateFlow<Int> = _queryGeneration.asStateFlow()

    @Volatile private var firstVisible = 0
    private var debounceJob: Job? = null
    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            val cache = catalog.loadResults()
            val f = cache?.filter?.let { Filters.sanitizeState(it, DEFAULT_GROUPS) } ?: Filters.DEFAULT_STATE
            _filter.value = f
            _search.value = f.q
            if (cache != null && pager.restore(cache, f)) {
                firstVisible = cache.firstVisible
                _restoreScroll.value = cache.firstVisible
                pager.refreshQuietly { firstVisible < NEAR_TOP_ITEMS }
            } else {
                pager.show(f)
            }
        }
        // When the connection comes back, a failed load tries again by itself.
        viewModelScope.launch {
            var wasUp = false
            link.collect { l ->
                val up = l is LinkState.Up
                if (up && !wasUp && results.value.error != null) pager.retry()
                wasUp = up
            }
        }
    }

    fun onSearchChange(text: String) {
        _search.value = text.take(Filters.MAX_QUERY)
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            commitSearch()
        }
    }

    /** filters.js commitSearch: only a changed (trimmed) text starts a new search. */
    fun commitSearch() {
        debounceJob?.cancel()
        val q = _search.value
        val f = _filter.value
        if (q.trim() == f.q.trim()) {
            if (q != f.q) _filter.value = f.copy(q = q)
            return
        }
        commit(f.copy(q = q))
    }

    fun clearSearch() {
        _search.value = ""
        commitSearch()
    }

    fun onSort(value: String) = commit(SortMenu.apply(_filter.value, value))

    fun onQuick(quick: QuickToggles.Quick) {
        val r = QuickToggles.toggleQuick(_filter.value, quick)
        commit(r.state, fromQuick = true)
    }

    fun resetToDefaults() {
        _search.value = ""
        commit(Filters.DEFAULT_STATE)
    }

    private fun commit(next: FilterState, fromQuick: Boolean = false) {
        val before = _filter.value
        var s = Filters.normalizeState(next)
        if (!fromQuick) s = QuickToggles.dropStalePrev(before, s)
        _filter.value = s
        if (Filters.queryKey(s) != Filters.queryKey(before)) _queryGeneration.value++
        pager.show(s)
    }

    fun loadMore() = pager.loadMore()

    fun retry() = pager.retry()

    fun refresh() = pager.refresh()

    fun onScrolled(firstVisibleItem: Int) {
        firstVisible = firstVisibleItem
    }

    fun restoreScrollDone() {
        _restoreScroll.value = null
    }

    /** Saves the result set and scroll position (the screen calls this when the app goes to the background). */
    fun saveNow() {
        saveJob?.cancel()
        val snap = pager.snapshot(firstVisible, clock()) ?: return
        viewModelScope.launch { catalog.saveResults(snap) }
    }

    private fun saveSoon() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            pager.snapshot(firstVisible, clock())?.let { catalog.saveResults(it) }
        }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 450L
        const val SAVE_DELAY_MS = 600L
        /** A quiet refresh may replace the restored grid while the user is within the first rows. */
        const val NEAR_TOP_ITEMS = 9
    }
}
