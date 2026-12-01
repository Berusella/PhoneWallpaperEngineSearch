package io.github.berusella.wesearch.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.data.BrowseStores
import io.github.berusella.wesearch.data.SettingsRepo
import io.github.berusella.wesearch.logic.ActiveChips
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.logic.DEFAULT_GROUPS
import io.github.berusella.wesearch.logic.FilterDraft
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.Preset
import io.github.berusella.wesearch.logic.Presets
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.RawFilterState
import io.github.berusella.wesearch.logic.SortMenu
import io.github.berusella.wesearch.logic.TagValue
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.CatalogRepository
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.ResultsPager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Browse: the committed filter, the search field's text, the results ([ResultsPager]), the
 * filter sheet's draft, presets and the layout. Survives tab switches and the detail screen
 * (the activity handles rotation itself).
 *
 * The filter, presets and settings are small files read once here, before the first frame,
 * so a cold start shows the saved filter and layout at once; the results cache (bigger) is
 * read in the background and put on screen if it belongs to that filter.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModel(
    private val catalog: CatalogRepository,
    val link: StateFlow<LinkState>,
    private val stores: BrowseStores? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    /** The app's shared settings.json; without one (tests) Browse keeps its own copy. */
    settingsRepo: SettingsRepo? = null,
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

    private val settingsRepo: SettingsRepo = settingsRepo ?: SettingsRepo(stores?.settings, viewModelScope, log)
    val settings: StateFlow<AppSettings> = this.settingsRepo.state

    private val _presets = MutableStateFlow<List<Preset>>(emptyList())
    val presets: StateFlow<List<Preset>> = _presets.asStateFlow()

    private val draftHolder = FilterDraft(DEFAULT_GROUPS)

    /** The filter sheet's working copy; null while the sheet is closed. */
    val draft: StateFlow<FilterState?> = draftHolder.state

    /** File writes, one at a time and in order. */
    private val io = Dispatchers.IO.limitedParallelism(1)

    @Volatile private var firstVisible = 0
    private var debounceJob: Job? = null
    private var saveJob: Job? = null

    init {
        val saved = stores?.let { s ->
            _presets.value = guard("presets.json") { s.presets.load() } ?: emptyList()
            guard("filters.json") { s.filters.load() }
        }
        if (saved != null) {
            _filter.value = saved
            _search.value = saved.q
        }
        val startFilter = _filter.value
        viewModelScope.launch {
            val cache = catalog.loadResults()
            // A change the user committed while the cache was read wins (review D-L6): it is
            // already on screen and in filters.json, so nothing here may set the filter back.
            val changed = _filter.value != startFilter
            val f = when {
                changed || saved != null -> _filter.value
                else -> (stores?.filters?.fromLegacy(cache?.filter) ?: cache?.filter?.let { Filters.sanitizeState(Filters.migrateSavedState(it), DEFAULT_GROUPS) })
                    ?.also { persistFilter(it) } // carried over from the stage 2 results cache
                    ?: Filters.DEFAULT_STATE
            }
            if (f != _filter.value) {
                _filter.value = f
                _search.value = f.q
            }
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

    private inline fun <T> guard(name: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        log("$name could not be loaded (${e.javaClass.simpleName}); using the defaults")
        null
    }

    // ---- search, sort, quick toggles, chips ----------------------------------------------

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
            if (q != f.q) {
                _filter.value = f.copy(q = q)
                persistFilter(_filter.value)
            }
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

    fun onRemoveChip(chip: ActiveChips.Chip) = commit(ActiveChips.remove(_filter.value, chip))

    /** "Remove size limit" on the empty and paused states (the chip does the same). */
    fun clearSizeLimit() = commit(_filter.value.copy(maxSizeMb = null))

    /** The bar's (and the empty state's) Clear all: no tags, no search text, default sort. */
    fun clearAll() {
        debounceJob?.cancel()
        _search.value = ""
        commit(Filters.emptyState())
    }

    fun resetToDefaults() {
        debounceJob?.cancel()
        _search.value = ""
        commit(Filters.DEFAULT_STATE)
    }

    /**
     * A tag button on the detail screen: includes "Group:Tag" [key] (an excluded tag flips to
     * included) and reloads. Returns the filter before, for Undo, or null when Browse already
     * includes it (nothing changes).
     */
    fun includeTag(key: String): FilterState? {
        val before = _filter.value
        if (before.tags[key] == TagValue.INC) return null
        debounceJob?.cancel()
        commit(Filters.setTag(before, key, TagValue.INC))
        return before
    }

    /** Undo of [includeTag]: the earlier filter (and its search text) back. */
    fun restoreFilter(state: FilterState) {
        debounceJob?.cancel()
        _search.value = state.q
        commit(state)
    }

    private fun commit(next: FilterState, fromQuick: Boolean = false) {
        val before = _filter.value
        var s = Filters.normalizeState(next)
        if (!fromQuick) s = QuickToggles.dropStalePrev(before, s)
        _filter.value = s
        if (s.q != before.q) {
            debounceJob?.cancel()
            _search.value = s.q
        }
        persistFilter(s)
        if (Filters.queryKey(s) != Filters.queryKey(before)) _queryGeneration.value++
        pager.show(s)
    }

    private fun persistFilter(s: FilterState) {
        val store = stores?.filters ?: return
        viewModelScope.launch(io) {
            try {
                store.save(s)
            } catch (e: Exception) {
                log("Could not save filters.json: ${e.javaClass.simpleName}")
            }
        }
    }

    // ---- filter sheet --------------------------------------------------------------------

    fun openSheet() = draftHolder.open(_filter.value)

    fun onDraftTag(key: String) = draftHolder.cycle(key)

    fun onDraftMatch(match: String) = draftHolder.setMatch(match)

    fun onDraftMaxSize(maxMb: Double?) = draftHolder.setMaxSize(maxMb)

    fun onDraftClearAll() = draftHolder.clearAll()

    fun onDraftDefaults() = draftHolder.resetToDefaults()

    fun applySheet() {
        draftHolder.apply()?.let { commit(it) }
    }

    fun closeSheet() = draftHolder.cancel()

    fun setShowWebApp(on: Boolean) = updateSettings { it.copy(showWebApp = on) }

    // ---- presets -------------------------------------------------------------------------

    /** Saves the sheet's draft (or the committed filter) under [name]; an existing name is replaced. */
    fun savePreset(name: String) {
        val state = Filters.normalizeState(draftHolder.state.value ?: _filter.value)
        val list = _presets.value
        var id = java.lang.Long.toString(clock(), 36)
        while (list.any { it.id == id }) id += "x"
        val next = Presets.savePreset(list, name, state, id)
        if (next !== list) setPresets(next)
    }

    fun renamePreset(id: String, name: String) = setPresets(Presets.renamePreset(_presets.value, id, name))

    fun deletePreset(id: String) = setPresets(Presets.deletePreset(_presets.value, id))

    /** Closes the sheet (dropping the draft) and commits the preset's filter. */
    fun applyPreset(id: String) {
        val p = _presets.value.firstOrNull { it.id == id } ?: return
        draftHolder.cancel()
        val next = Filters.sanitizeState(RawFilterState.of(p.state), DEFAULT_GROUPS)
        debounceJob?.cancel()
        _search.value = next.q
        commit(next)
    }

    private fun setPresets(list: List<Preset>) {
        _presets.value = list
        val store = stores?.presets ?: return
        viewModelScope.launch(io) {
            try {
                store.save(list)
            } catch (e: Exception) {
                log("Could not save presets.json: ${e.javaClass.simpleName}")
            }
        }
    }

    // ---- layout and settings -------------------------------------------------------------

    fun setLayout(layout: BrowseLayout) = updateSettings { it.copy(layout = layout.wire) }

    /** Favorites keeps its own layout (stage 6; one shared layout before). */
    fun setFavoritesLayout(layout: BrowseLayout) = updateSettings { it.copy(favoritesLayout = layout.wire) }

    private fun updateSettings(change: (AppSettings) -> AppSettings) = settingsRepo.update(change)

    // ---- results -------------------------------------------------------------------------

    fun loadMore() = pager.loadMore()

    /** "Load more" under a size limit: more Steam pages after a load stopped at the size limit's cap. */
    fun continueLoading() = pager.continueLoading()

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
