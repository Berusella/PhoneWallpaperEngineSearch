package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.ui.detail.DetailLoader
import io.github.berusella.wesearch.ui.detail.DetailStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import weworkshop.steam.WorkshopItem
import java.io.IOException

class DetailLoaderTest {
    private fun item(id: Long, creator: Long = 77) = WorkshopItem(
        id = id, title = "Item $id", previewUrl = "", type = "Scene", ageRating = null, category = null, tags = emptyList(),
        fileSize = 0, subscriptions = 0, lifetimeSubscriptions = 0, favorited = 0, views = 0, score = null, votesUp = null,
        votesDown = null, timeCreated = 0, timeUpdated = 0, creatorId = creator, creatorName = null, shortDescription = "",
    )

    @Test
    fun instantDataThenFullDetailsAndAuthor() = runTest {
        val base = item(1)
        val full = item(1).copy(title = "Full title")
        var refreshed: WorkshopItem? = null
        val l = DetailLoader(1, base, fetch = { full }, authorName = { if (it == 77L) "Author" else null }, onLoaded = { refreshed = it })
        assertEquals(DetailStatus.LOADING, l.state.value.status)
        assertEquals("Item 1", l.state.value.item?.title)
        l.load()
        assertEquals(DetailStatus.READY, l.state.value.status)
        assertEquals("Full title", l.state.value.item?.title)
        assertEquals("Author", l.state.value.author)
        assertEquals(full, refreshed)
    }

    @Test
    fun errorKeepsTheInstantDataAndRetryWorks() = runTest {
        var fail = true
        val l = DetailLoader(2, item(2), fetch = { if (fail) throw IOException("no answer in time") else item(2) }, describe = { "Steam: ${it.message}" })
        l.load()
        assertEquals(DetailStatus.ERROR, l.state.value.status)
        assertEquals("Steam: no answer in time", l.state.value.error)
        assertEquals("Item 2", l.state.value.item?.title)
        fail = false
        l.load()
        assertEquals(DetailStatus.READY, l.state.value.status)
        assertNull(l.state.value.error)
        assertNull(l.state.value.author)
    }

    @Test
    fun goneFromSteamIsNotFound() = runTest {
        val l = DetailLoader(3, null, fetch = { null })
        l.load()
        assertEquals(DetailStatus.NOT_FOUND, l.state.value.status)
        assertNull(l.state.value.item)
    }
}
