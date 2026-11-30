package weworkshop.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Each case's expected fields are the output of we-browser's `build_query()` for the same
 * arguments (return_* flags left out), recorded on 2026-11-30.
 */
class WorkshopQueryTest {
    private fun p(q: WorkshopQuery) = q.params()

    @Test
    fun defaultIsPopularOverSevenDays() {
        // {} => query_type 3, cursor *, numperpage 30, days 7
        val r = p(WorkshopQuery())
        assertEquals(431960, r.appId)
        assertEquals(3, r.queryType)
        assertEquals("*", r.cursor)
        assertEquals(30, r.numPerPage)
        assertEquals(7, r.days)
        assertNull(r.searchText)
        assertEquals(emptyList<List<String>>(), r.tagGroups)
        assertEquals(emptyList<String>(), r.excludedTags)
        assertFalse(r.totalOnly)
    }

    @Test
    fun popularAllTimeIsRankedByVoteWithoutDays() {
        // {sort: popular, days: all} and {days: 0} => query_type 0, no days
        for (days in listOf(null, 0)) {
            val r = p(WorkshopQuery(sort = WorkshopSort.POPULAR, days = days))
            assertEquals(0, r.queryType)
            assertNull(r.days)
        }
        // {days: 365} => query_type 3, days 365
        assertEquals(365, p(WorkshopQuery(days = 365)).days)
    }

    @Test
    fun sortsMapToQueryTypesAndOnlyPopularSendsDays() {
        val expected = mapOf(
            WorkshopSort.RECENT to 1, WorkshopSort.SUBSCRIBED to 9, WorkshopSort.TOP to 0,
            WorkshopSort.UPDATED to 21, WorkshopSort.RELEVANCE to 12,
        )
        for ((sort, qt) in expected) {
            // {sort: recent, days: 30} => query_type 1, no days
            val r = p(WorkshopQuery(sort = sort, days = 30))
            assertEquals(sort.key, qt, r.queryType)
            assertNull(sort.key, r.days)
        }
        assertEquals(WorkshopSort.UPDATED, WorkshopSort.of("Updated"))
    }

    @Test
    fun invalidDaysSortAndMatchAreRejected() {
        for (days in listOf(14, -1, 3650)) {
            try {
                p(WorkshopQuery(days = days))
                fail("days $days accepted")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.startsWith("days must be one of"))
            }
        }
        assertThrows { WorkshopSort.of("nope") }
        assertThrows { MatchMode.of("some") }
    }

    @Test
    fun searchTextIsTrimmedAndCappedAt200CodePoints() {
        // {sort: relevance, q: "  cyberpunk  "} => search_text "cyberpunk"
        val r = p(WorkshopQuery(sort = WorkshopSort.RELEVANCE, text = "  cyberpunk  "))
        assertEquals(12, r.queryType)
        assertEquals("cyberpunk", r.searchText)
        // {q: "x" * 250} => 200 x
        assertEquals("x".repeat(200), p(WorkshopQuery(text = "x".repeat(250))).searchText)
        // Python slices code points; a surrogate pair is not split.
        val emoji = "😀".repeat(201)
        assertEquals("😀".repeat(200), p(WorkshopQuery(text = emoji)).searchText)
        assertNull(p(WorkshopQuery(text = "   ")).searchText)
        // Quotes pass through unchanged (phrase search).
        assertEquals("\"three body\"", p(WorkshopQuery(text = "\"three body\"")).searchText)
    }

    private val mixed = listOf(
        GroupTag("Type", "Video"), GroupTag("Type", "Scene"), GroupTag("Genre", "Anime"),
        GroupTag("genre", "Nature"), GroupTag("Type", "Scene"),
    )

    @Test
    fun groupModeIsOneTaggroupPerGroupSortedByLowercaseGroup() {
        // => taggroups [[Anime, Nature], [Scene, Video]], excludedtags [Anime, Mature]
        val r = p(WorkshopQuery(include = mixed, exclude = listOf("Mature", " ", "Anime", "Mature")))
        assertEquals(listOf(listOf("Anime", "Nature"), listOf("Scene", "Video")), r.tagGroups)
        assertEquals(listOf("Anime", "Mature"), r.excludedTags)
    }

    @Test
    fun allModeIsOneTaggroupPerTag() {
        // => taggroups [[Anime], [Scene], [Video]]
        val r = p(WorkshopQuery(include = mixed.take(3), match = MatchMode.ALL))
        assertEquals(listOf(listOf("Anime"), listOf("Scene"), listOf("Video")), r.tagGroups)
    }

    @Test
    fun anyModeIsOneTaggroupWithEveryTag() {
        // => taggroups [[Anime, Scene, Video]]
        val r = p(WorkshopQuery(include = mixed.take(3), match = MatchMode.ANY))
        assertEquals(listOf(listOf("Anime", "Scene", "Video")), r.tagGroups)
    }

    @Test
    fun blankTagsAreDroppedAndPerPageIsClamped() {
        // {include: [(Type, " "), (Age Rating, Everyone)], per_page: 500} => numperpage 100, taggroups [[Everyone]]
        val r = p(WorkshopQuery(include = listOf(GroupTag("Type", " "), GroupTag("Age Rating", "Everyone")), perPage = 500))
        assertEquals(100, r.numPerPage)
        assertEquals(listOf(listOf("Everyone")), r.tagGroups)
        // {per_page: 0} => numperpage 1
        assertEquals(1, p(WorkshopQuery(perPage = 0)).numPerPage)
    }

    @Test
    fun totalOnlyAsksForNoItems() {
        val r = p(WorkshopQuery(totalOnly = true))
        assertTrue(r.totalOnly)
        assertEquals(0, r.numPerPage)
    }

    @Test
    fun cursorIsPassedThroughAndEmptyMeansFirstPage() {
        assertEquals("AoIIQ0Q6N3jpgZNj", WorkshopQuery().params("AoIIQ0Q6N3jpgZNj").cursor)
        assertEquals("*", WorkshopQuery().params("").cursor)
    }

    @Test
    fun protobufRequestCarriesEveryField() {
        val req = WorkshopQuery(
            text = "rain", include = mixed, exclude = listOf("Mature"), language = 0,
        ).params("abc").toRequest()
        assertEquals(431960, req.appid)
        assertEquals(3, req.queryType)
        assertEquals(7, req.days)
        assertEquals("abc", req.cursor)
        assertEquals(30, req.numperpage)
        assertEquals("rain", req.searchText)
        assertEquals(listOf(listOf("Anime", "Nature"), listOf("Scene", "Video")), req.taggroupsList.map { it.tagsList.toList() })
        assertEquals(listOf("Mature"), req.excludedtagsList.toList())
        assertTrue(req.returnTags && req.returnVoteData && req.returnShortDescription && req.returnPreviews)
        assertFalse(req.returnDetails)
        assertFalse(req.hasTotalonly())
        assertEquals(0, req.language)
        assertFalse(WorkshopQuery(days = null).params().toRequest().hasDays())
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
            fail("no exception")
        } catch (_: IllegalArgumentException) {
        }
    }
}
