package io.github.berusella.wesearch.steam

import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.SortMenu
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.Page
import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopQuery
import java.io.IOException

/**
 * A scripted Workshop: [total] items with ids base+1.., pages of the query's perPage, cursors
 * "c1", "c2", ...; the end echoes the cursor (as Steam does). Hooks inject duplicates, failures
 * and delays.
 */
class FakeCatalog(
    var total: Int = 100,
    var delayMs: Long = 100,
    /** Ids per query text, so two queries give different items. */
    val baseFor: (WorkshopQuery) -> Long = { if (it.text.isEmpty()) 1000 else 5000 },
) {
    val calls = mutableListOf<Pair<WorkshopQuery, String>>()
    var failNext = 0
    /** Page index -> extra ids returned again on that page (duplicates from earlier pages). */
    val repeatOnPage = mutableMapOf<Int, List<Long>>()
    /** Pages from this index on return no new items (only repeats). */
    var stuckFrom: Int? = null
    /** File size in bytes per id (the size-limit tests). */
    var sizeOf: (Long) -> Long = { 1_000_000 }

    suspend fun query(q: WorkshopQuery, cursor: String): Page {
        calls += q to cursor
        delay(delayMs)
        if (failNext > 0) {
            failNext--
            throw IOException("timed out after 20s waiting to query the Workshop")
        }
        val index = if (cursor == "*") 0 else cursor.removePrefix("c").toInt()
        val base = baseFor(q)
        val from = index * q.perPage
        val ids = if (stuckFrom != null && index >= stuckFrom!!) listOf(base + 1) else (from until minOf(total, from + q.perPage)).map { base + 1 + it }
        val items = (ids + (repeatOnPage[index] ?: emptyList())).map { item(it).copy(fileSize = sizeOf(it)) }
        val next = if (from + q.perPage < total || stuckFrom != null) "c${index + 1}" else cursor
        return Page.of(total.toLong(), cursor, next, items.size, items)
    }

    companion object {
        fun item(id: Long) = WorkshopItem(
            id = id, title = "Item $id", previewUrl = "", type = "Scene", ageRating = "Everyone", category = "Wallpaper",
            tags = emptyList(), fileSize = 1_000_000, subscriptions = 10, lifetimeSubscriptions = 10, favorited = 0,
            views = 0, score = null, votesUp = null, votesDown = null, timeCreated = 0, timeUpdated = 0, creatorId = 1,
            creatorName = null, shortDescription = "",
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PagingTest {
    private class Setup(scope: TestScope, val fake: FakeCatalog = FakeCatalog(), var now: Long = 0) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val repo = CatalogRepository(source = fake::query, clock = { now }, io = dispatcher)
        val pager = ResultsPager(scope, repo)
    }

    private val def = Filters.DEFAULT_STATE

    @Test
    fun firstPageThenMoreUntilTheEnd() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        assertTrue(s.pager.state.value.loading)
        assertTrue(s.pager.state.value.items.isEmpty())
        advanceUntilIdle()
        var st = s.pager.state.value
        assertEquals(30, st.items.size)
        assertEquals(100L, st.total)
        assertTrue(st.hasMore)
        assertFalse(st.loading)
        repeat(3) {
            s.pager.loadMore()
            advanceUntilIdle()
        }
        st = s.pager.state.value
        assertEquals(100, st.items.size)
        assertFalse(st.hasMore)
        assertEquals((1001L..1100L).toList(), st.items.map { it.id })
        // At the end nothing more is asked for.
        val calls = s.fake.calls.size
        s.pager.loadMore()
        advanceUntilIdle()
        assertEquals(calls, s.fake.calls.size)
    }

    @Test
    fun oneRequestAtATime() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        s.pager.loadMore()
        s.pager.loadMore()
        s.pager.loadMore()
        advanceUntilIdle()
        assertEquals(2, s.fake.calls.size)
        assertEquals(60, s.pager.state.value.items.size)
    }

    @Test
    fun duplicatesAcrossPagesAreDropped() = runTest {
        val s = Setup(this)
        s.fake.repeatOnPage[1] = listOf(1001L, 1002L, 1030L)
        s.pager.show(def)
        advanceUntilIdle()
        s.pager.loadMore()
        advanceUntilIdle()
        val ids = s.pager.state.value.items.map { it.id }
        assertEquals(60, ids.size)
        assertEquals(ids.distinct(), ids)
    }

    @Test
    fun pagesWithNothingNewStopAfterThree() = runTest {
        val s = Setup(this)
        s.fake.stuckFrom = 1
        s.pager.show(def)
        advanceUntilIdle()
        repeat(10) {
            s.pager.loadMore()
            advanceUntilIdle()
        }
        assertFalse(s.pager.state.value.hasMore)
        assertEquals(4, s.fake.calls.size) // page 1 + three pages without new items
    }

    @Test
    fun staleAnswerForAnOldQueryIsDropped() = runTest {
        val s = Setup(this)
        s.fake.delayMs = 1_000
        s.pager.show(def)
        // Before the first answer arrives, the user searches.
        testScheduler.advanceTimeBy(500)
        val searched = def.copy(q = "neon")
        s.pager.show(searched)
        advanceUntilIdle()
        val st = s.pager.state.value
        assertEquals(Filters.queryKey(searched), st.key)
        assertTrue(st.items.all { it.id > 5000 })
        assertEquals(30, st.items.size)
    }

    @Test
    fun showingTheSameQueryAgainDoesNothing() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        s.pager.show(def.copy(prev = mapOf("Type" to emptyMap())))
        advanceUntilIdle()
        assertEquals(1, s.fake.calls.size)
        s.pager.show(SortMenu.apply(def, "top"))
        advanceUntilIdle()
        assertEquals(2, s.fake.calls.size)
    }

    @Test
    fun errorThenRetry() = runTest {
        val s = Setup(this)
        s.fake.failNext = 1
        s.pager.show(def)
        advanceUntilIdle()
        var st = s.pager.state.value
        assertEquals("no answer in time", st.error)
        assertTrue(st.items.isEmpty())
        assertFalse(st.loading)
        s.pager.retry()
        advanceUntilIdle()
        st = s.pager.state.value
        assertNull(st.error)
        assertEquals(30, st.items.size)
        // A failed next page keeps the items and blocks scrolling until Retry.
        s.fake.failNext = 1
        s.pager.loadMore()
        advanceUntilIdle()
        assertNotNull(s.pager.state.value.error)
        assertEquals(30, s.pager.state.value.items.size)
        val calls = s.fake.calls.size
        s.pager.loadMore()
        advanceUntilIdle()
        assertEquals(calls, s.fake.calls.size)
        s.pager.retry()
        advanceUntilIdle()
        assertEquals(60, s.pager.state.value.items.size)
    }

    @Test
    fun memoryCacheServesWithinTheTtlOnly() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        s.pager.show(def.copy(sort = "top"))
        advanceUntilIdle()
        s.pager.show(def)
        advanceUntilIdle()
        assertEquals(2, s.repo.requests)
        assertEquals(30, s.pager.state.value.items.size)
        s.now += CatalogRepository.SEARCH_TTL_MS + 1
        s.pager.show(def.copy(sort = "top"))
        advanceUntilIdle()
        assertEquals(3, s.repo.requests)
    }

    @Test
    fun pullToRefreshBypassesTheCacheAndReplacesTheList() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        s.pager.loadMore()
        advanceUntilIdle()
        assertEquals(60, s.pager.state.value.items.size)
        s.pager.refresh()
        assertTrue(s.pager.state.value.refreshing)
        advanceUntilIdle()
        val st = s.pager.state.value
        assertFalse(st.refreshing)
        assertEquals(30, st.items.size)
        assertEquals(3, s.repo.requests)
    }

    @Test
    fun snapshotRestoreAndQuietRefresh() = runTest {
        val s = Setup(this)
        s.fake.total = 400
        s.pager.show(def)
        advanceUntilIdle()
        repeat(5) {
            s.pager.loadMore()
            advanceUntilIdle()
        }
        assertEquals(180, s.pager.state.value.items.size)
        val snap = s.pager.snapshot(firstVisible = 40, now = 7)!!
        assertEquals(150, snap.items.size)
        assertEquals("c5", snap.cursor)
        assertEquals(40, snap.firstVisible)
        assertEquals(Filters.queryKey(def), snap.key)

        // A new process: restore, then the same first page from Steam keeps the grid.
        val t = Setup(this, s.fake)
        assertNull(snap.filter)
        assertTrue(t.pager.restore(snap, def))
        var st = t.pager.state.value
        assertTrue(st.restored)
        assertEquals(150, st.items.size)
        t.pager.refreshQuietly { false }
        advanceUntilIdle()
        st = t.pager.state.value
        assertFalse(st.restored)
        assertEquals(150, st.items.size)
        // Scrolling continues from the saved cursor.
        t.pager.loadMore()
        advanceUntilIdle()
        assertEquals(180, t.pager.state.value.items.size)
        assertEquals("c5", s.fake.calls.last().second)
    }

    @Test
    fun restoreRefusesAnotherQuery() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        val snap = s.pager.snapshot(0, 1)!!
        val t = Setup(this, s.fake)
        assertFalse(t.pager.restore(snap, def.copy(q = "other")))
    }

    @Test
    fun quietRefreshFailureKeepsTheSavedGrid() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        val snap = s.pager.snapshot(0, 1)!!
        val t = Setup(this, s.fake)
        t.pager.restore(snap, def)
        s.fake.failNext = 1
        t.pager.refreshQuietly { true }
        advanceUntilIdle()
        val st = t.pager.state.value
        assertEquals(30, st.items.size)
        assertTrue(st.restored)
        assertNotNull(st.error)
        // Retry repeats the quiet refresh.
        t.pager.retry()
        advanceUntilIdle()
        assertFalse(t.pager.state.value.restored)
        assertNull(t.pager.state.value.error)
    }

    // ---- size limit (client-side, Steam can't filter by size) ------------------------------
    // Under a limit Steam pages hold 100 items (Filters.LIMITED_PER_PAGE); a load fills 30 tiles.

    private val small = def.copy(maxSizeMb = 5.0)
    private val big = 300_000_000L

    @Test
    fun allTooBigStopsAtTheCapAndWaitsForLoadMore() = runTest {
        val s = Setup(this)
        s.fake.total = 10_000
        s.fake.sizeOf = { big }
        s.pager.show(small)
        advanceUntilIdle()
        var st = s.pager.state.value
        // The first page plus five more, then it stops instead of walking the whole catalogue.
        assertEquals(1 + ResultsPager.MAX_EXTRA_PAGES, s.fake.calls.size)
        assertEquals(listOf("*", "c1", "c2", "c3", "c4", "c5"), s.fake.calls.map { it.second })
        assertTrue(s.fake.calls.all { it.first.perPage == Filters.LIMITED_PER_PAGE })
        assertTrue(st.items.isEmpty())
        assertEquals(600, st.hidden)
        assertTrue(st.paused)
        assertTrue(st.hasMore)
        assertFalse(st.loading)
        assertEquals(5.0, st.maxSizeMb)
        // Scrolling (load-more) doesn't start another round by itself.
        repeat(3) {
            s.pager.loadMore()
            advanceUntilIdle()
        }
        assertEquals(6, s.fake.calls.size)
        // Load more: the next round, from the right cursor.
        s.pager.continueLoading()
        advanceUntilIdle()
        st = s.pager.state.value
        assertEquals(12, s.fake.calls.size)
        assertEquals("c6", s.fake.calls[6].second)
        assertEquals(1200, st.hidden)
        assertTrue(st.paused)
    }

    @Test
    fun fivePercentPassingFillsAPagePerLoadAndCountsHonestly() = runTest {
        val s = Setup(this)
        s.fake.total = 100_000
        s.fake.sizeOf = { id -> if (id % 20 == 0L) 3_000_000 else big } // 5 in every 100
        s.pager.show(small)
        advanceUntilIdle()
        var st = s.pager.state.value
        // Six pages of 100 give 30 small items: exactly one screen, no pause.
        assertEquals(6, s.fake.calls.size)
        assertEquals(30, st.items.size)
        assertEquals(570, st.hidden)
        assertFalse(st.paused)
        assertTrue(st.hasMore)
        // Every item Steam sent is either on screen or counted as hidden.
        assertEquals(s.fake.calls.size * 100, st.items.size + st.hidden)
        s.pager.loadMore()
        advanceUntilIdle()
        st = s.pager.state.value
        assertEquals(12, s.fake.calls.size)
        assertEquals(60, st.items.size)
        assertEquals(1140, st.hidden)
        assertEquals(1200, st.items.size + st.hidden)
        assertTrue(st.items.all { it.fileSize <= 5_000_000 })
        assertEquals(st.items.map { it.id }.sorted(), st.items.map { it.id })
        assertEquals("c11", s.fake.calls.last().second)
    }

    @Test
    fun onePercentPassingShowsWhatWasFoundAndPauses() = runTest {
        val s = Setup(this)
        s.fake.total = 100_000
        s.fake.sizeOf = { id -> if ((id - 1000) % 100 == 0L) 1_000_000 else big }
        s.pager.show(small)
        advanceUntilIdle()
        var st = s.pager.state.value
        assertEquals(6, s.fake.calls.size)
        assertEquals(listOf(1100L, 1200L, 1300L, 1400L, 1500L, 1600L), st.items.map { it.id })
        assertEquals(594, st.hidden)
        assertTrue(st.paused)
        s.pager.loadMore()
        advanceUntilIdle()
        assertEquals(6, s.fake.calls.size)
        s.pager.continueLoading()
        advanceUntilIdle()
        st = s.pager.state.value
        assertEquals(12, s.fake.calls.size)
        assertEquals(12, st.items.size)
        assertEquals(1188, st.hidden)
        assertTrue(st.paused)
    }

    @Test
    fun mixedSizesNeedOnlyTheFirstPage() = runTest {
        val s = Setup(this)
        s.fake.total = 1_000
        s.fake.sizeOf = { id -> if (id % 3 == 0L) 2_000_000 else big }
        s.pager.show(small)
        advanceUntilIdle()
        var st = s.pager.state.value
        assertEquals(1, s.fake.calls.size)
        assertEquals(33, st.items.size)
        assertEquals(67, st.hidden)
        s.pager.loadMore()
        advanceUntilIdle()
        st = s.pager.state.value
        assertEquals(2, s.fake.calls.size)
        assertEquals(67, st.items.size)
        assertEquals(133, st.hidden)
        assertEquals(st.items.map { it.id }.distinct(), st.items.map { it.id })
    }

    @Test
    fun unknownSizesAndSizesAtTheLimitStay() = runTest {
        val s = Setup(this)
        s.fake.sizeOf = { id -> if (id % 2 == 0L) 0 else 5_000_000 } // unknown, or exactly at the limit
        s.pager.show(small)
        advanceUntilIdle()
        val st = s.pager.state.value
        assertEquals(1, s.fake.calls.size)
        assertEquals(100, st.items.size)
        assertEquals(0, st.hidden)
        assertFalse(st.paused)
    }

    @Test
    fun decimalLimit() = runTest {
        val s = Setup(this)
        s.fake.sizeOf = { id -> if (id % 2 == 0L) 500_000 else 500_001 }
        s.pager.show(def.copy(maxSizeMb = 0.5))
        advanceUntilIdle()
        val st = s.pager.state.value
        assertEquals(50, st.items.size)
        assertEquals(50, st.hidden)
    }

    @Test
    fun endOfTheCatalogueWithEverythingTooBigIsTheEnd() = runTest {
        val s = Setup(this)
        s.fake.total = 150
        s.fake.sizeOf = { big }
        s.pager.show(small)
        advanceUntilIdle()
        val st = s.pager.state.value
        assertEquals(2, s.fake.calls.size)
        assertTrue(st.items.isEmpty())
        assertEquals(150, st.hidden)
        assertFalse(st.hasMore)
        assertFalse(st.paused)
    }

    @Test
    fun aRepeatedLargeItemIsCountedOnce() = runTest {
        val s = Setup(this)
        s.fake.total = 1_000
        s.fake.sizeOf = { id -> if (id <= 1080) big else 1_000_000 }
        s.fake.repeatOnPage[1] = listOf(1001L, 1002L, 1140L)
        s.pager.show(small)
        advanceUntilIdle()
        // Page 1 shows 20 (80 too big), so the same load takes page 2, which repeats two of them.
        val st = s.pager.state.value
        assertEquals(2, s.fake.calls.size)
        assertEquals(80, st.hidden)
        assertEquals(120, st.items.size)
        assertEquals(st.items.map { it.id }.distinct(), st.items.map { it.id })
    }

    @Test
    fun changingTheLimitReusesSteamPagesAndTheCacheKeepsTheLimit() = runTest {
        val s = Setup(this)
        s.fake.total = 1_000
        s.fake.sizeOf = { id -> if (id % 2 == 0L) 2_000_000 else 20_000_000 }
        s.pager.show(def)
        advanceUntilIdle()
        assertEquals(30, s.pager.state.value.items.size)
        assertEquals(1, s.repo.requests)
        s.pager.show(small)
        advanceUntilIdle()
        assertEquals(2, s.repo.requests)
        var st = s.pager.state.value
        assertEquals(Filters.queryKey(small), st.key)
        assertEquals(50, st.items.size)
        assertEquals(50, st.hidden)
        // Another limit on the same search: the same Steam pages, from the memory cache.
        s.pager.show(def.copy(maxSizeMb = 25.0))
        advanceUntilIdle()
        assertEquals(2, s.repo.requests)
        assertEquals(100, s.pager.state.value.items.size)
        assertEquals(0, s.pager.state.value.hidden)
        s.pager.show(small)
        advanceUntilIdle()
        // The disk cache carries the limit's key and the hidden count; another limit doesn't match it.
        val snap = s.pager.snapshot(0, 1)!!
        assertEquals(50, snap.hidden)
        assertEquals("c1", snap.cursor)
        val t = Setup(this, s.fake)
        assertFalse(t.pager.restore(snap, def))
        assertFalse(t.pager.restore(snap, def.copy(maxSizeMb = 6.0)))
        assertTrue(t.pager.restore(snap, small))
        st = t.pager.state.value
        assertEquals(50, st.hidden)
        assertEquals(5.0, st.maxSizeMb)
        // Scrolling on continues from the saved cursor, still under the limit.
        t.pager.loadMore()
        advanceUntilIdle()
        st = t.pager.state.value
        assertEquals(100, st.items.size)
        assertEquals("c1", s.fake.calls.last().second)
        assertTrue(st.items.all { it.fileSize <= 5_000_000 })
    }

    @Test
    fun pullToRefreshAppliesTheLimit() = runTest {
        val s = Setup(this)
        s.fake.sizeOf = { id -> if (id % 2 == 0L) 2_000_000 else big }
        s.pager.show(small)
        advanceUntilIdle()
        s.pager.refresh()
        advanceUntilIdle()
        val st = s.pager.state.value
        assertEquals(50, st.items.size)
        assertEquals(50, st.hidden)
        assertTrue(st.items.all { it.fileSize <= 5_000_000 })
    }

    @Test
    fun quietRefreshWithNewTopReplacesOnlyNearTheTop() = runTest {
        val s = Setup(this)
        s.pager.show(def)
        advanceUntilIdle()
        val snap = s.pager.snapshot(0, 1)!!.let { it.copy(items = it.items.reversed()) }
        val near = Setup(this, s.fake)
        near.pager.restore(snap, def)
        near.pager.refreshQuietly { true }
        advanceUntilIdle()
        assertEquals(1001L, near.pager.state.value.items.first().id)
        val far = Setup(this, s.fake)
        far.pager.restore(snap, def)
        far.pager.refreshQuietly { false }
        advanceUntilIdle()
        assertEquals(1030L, far.pager.state.value.items.first().id)
    }

    // ---- review D-M1: a refresh under a size limit whose first Steam page shows nothing ------

    @Test
    fun refreshUnderALimitWithNothingOnTheFirstPageLoadsOn() = runTest {
        val s = Setup(this)
        s.fake.total = 10_000
        s.fake.sizeOf = { id -> if (id <= 1100) big else 1_000_000 } // page 1 all too big
        s.pager.show(small)
        advanceUntilIdle()
        assertEquals(100, s.pager.state.value.items.size)
        s.now += CatalogRepository.SEARCH_TTL_MS + 1 // every page from Steam again
        val before = s.fake.calls.size
        s.pager.refresh()
        advanceUntilIdle()
        val st = s.pager.state.value
        assertEquals(listOf("*", "c1"), s.fake.calls.drop(before).map { it.second })
        assertEquals((1101L..1200L).toList(), st.items.map { it.id })
        assertEquals(100, st.items.size)
        assertEquals(100, st.hidden)
        assertFalse(st.loading)
        assertFalse(st.refreshing)
        assertFalse(st.paused)
        assertTrue(st.hasMore)
    }

    @Test
    fun refreshUnderALimitWithEverythingTooBigEndsPausedNotOnTheSkeleton() = runTest {
        val s = Setup(this)
        s.fake.total = 10_000
        s.fake.sizeOf = { big }
        s.pager.show(small)
        advanceUntilIdle()
        s.now += CatalogRepository.SEARCH_TTL_MS + 1 // every page from Steam again
        val before = s.fake.calls.size
        s.pager.refresh()
        advanceUntilIdle()
        val st = s.pager.state.value
        // The fresh first page plus at most five more, like a first load.
        assertEquals(1 + ResultsPager.MAX_EXTRA_PAGES, s.fake.calls.size - before)
        assertTrue(st.items.isEmpty())
        assertTrue(st.paused)
        assertTrue(st.hasMore)
        assertFalse(st.loading)
        // Load more works from there.
        s.pager.continueLoading()
        advanceUntilIdle()
        assertEquals(2 * (1 + ResultsPager.MAX_EXTRA_PAGES), s.fake.calls.size - before)
    }

    @Test
    fun quietRefreshUnderALimitWithNothingOnTheFirstPageKeepsTheSavedGrid() = runTest {
        val s = Setup(this)
        s.fake.total = 10_000
        var firstPageTooBig = false
        s.fake.sizeOf = { id -> if (firstPageTooBig && id <= 1100) big else 1_000_000 }
        s.pager.show(small)
        advanceUntilIdle()
        val snap = s.pager.snapshot(0, 1)!!
        assertEquals(100, snap.items.size)
        firstPageTooBig = true
        val t = Setup(this, s.fake)
        assertTrue(t.pager.restore(snap, small))
        t.pager.refreshQuietly { true }
        advanceUntilIdle()
        val st = t.pager.state.value
        assertEquals(100, st.items.size)
        assertFalse(st.loading)
        assertFalse(st.refreshing)
        assertFalse(st.restored)
    }

    @Test
    fun retryOfRestoredResultsUnderALimitNeverLeavesAnEmptyLoadingGrid() = runTest {
        val s = Setup(this)
        s.fake.total = 10_000
        var firstPageTooBig = false
        s.fake.sizeOf = { id -> if (firstPageTooBig && id <= 1100) big else 1_000_000 }
        s.pager.show(small)
        advanceUntilIdle()
        val snap = s.pager.snapshot(0, 1)!!
        firstPageTooBig = true
        val t = Setup(this, s.fake)
        t.pager.restore(snap, small)
        s.fake.failNext = 1
        t.pager.refreshQuietly { true }
        advanceUntilIdle()
        assertNotNull(t.pager.state.value.error)
        t.pager.retry()
        advanceUntilIdle()
        val st = t.pager.state.value
        assertTrue(st.items.isNotEmpty())
        assertFalse(st.loading)
        assertNull(st.error)
    }

    @Test
    fun quietRefreshUnderALimitDoesNotShrinkALongerSavedGrid() = runTest {
        val s = Setup(this)
        s.fake.total = 100_000
        s.fake.sizeOf = { id -> if (id % 20 == 0L) 3_000_000 else big } // 5 in every 100
        s.pager.show(small)
        advanceUntilIdle()
        s.pager.loadMore()
        advanceUntilIdle()
        assertEquals(60, s.pager.state.value.items.size)
        val snap = s.pager.snapshot(0, 1)!!
        val t = Setup(this, s.fake)
        assertTrue(t.pager.restore(snap, small))
        t.pager.refreshQuietly { true }
        advanceUntilIdle()
        val st = t.pager.state.value
        assertEquals(60, st.items.size)
        assertFalse(st.restored)
        assertEquals(1, s.fake.calls.size - 12)
    }
}
