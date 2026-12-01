package io.github.berusella.wesearch.ui.browse

import io.github.berusella.wesearch.data.BrowseStores
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.steam.CatalogRepository
import io.github.berusella.wesearch.steam.FakeCatalog
import io.github.berusella.wesearch.steam.LinkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

/** Review D-L6: a filter change in the first moment after a cold start is not set back. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelColdStartTest {
    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aChangeCommittedBeforeTheCacheIsReadStays() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val dir = Files.createTempDirectory("browse-vm").toFile()
        val stores = BrowseStores.inDir(dir)
        val saved = Filters.DEFAULT_STATE.copy(q = "saved")
        stores.filters.save(saved)
        val repo = CatalogRepository(source = FakeCatalog(delayMs = 10)::query, io = dispatcher)
        val vm = BrowseViewModel(repo, MutableStateFlow<LinkState>(LinkState.Down), stores = stores)
        assertEquals("saved", vm.filter.value.q)
        // The user commits a change before the init coroutine has read results-cache.json.
        val changed = saved.copy(q = "changed")
        vm.restoreFilter(changed)
        advanceUntilIdle()
        assertEquals("changed", vm.filter.value.q)
        assertEquals("changed", vm.search.value)
        assertEquals(Filters.queryKey(vm.filter.value), vm.results.value.key)
        dir.deleteRecursively()
    }

    @Test
    fun withoutAChangeTheSavedFilterIsShown() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val dir = Files.createTempDirectory("browse-vm").toFile()
        val stores = BrowseStores.inDir(dir)
        stores.filters.save(Filters.DEFAULT_STATE.copy(q = "saved"))
        val repo = CatalogRepository(source = FakeCatalog(delayMs = 10)::query, io = dispatcher)
        val vm = BrowseViewModel(repo, MutableStateFlow<LinkState>(LinkState.Down), stores = stores)
        advanceUntilIdle()
        assertEquals("saved", vm.filter.value.q)
        assertEquals(Filters.queryKey(vm.filter.value), vm.results.value.key)
        dir.deleteRecursively()
    }
}
