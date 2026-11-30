package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkshopIdsTest {
    @Test
    fun plainIds() {
        assertEquals(2717470446L, WorkshopIds.parse("2717470446"))
        assertEquals(2717470446L, WorkshopIds.parse("  2717470446\n"))
    }

    @Test
    fun steamLinks() {
        for (s in listOf(
            "https://steamcommunity.com/sharedfiles/filedetails/?id=2717470446",
            "http://steamcommunity.com/sharedfiles/filedetails/?id=2717470446",
            "steamcommunity.com/sharedfiles/filedetails/?id=2717470446",
            "https://www.steamcommunity.com/sharedfiles/filedetails?id=2717470446",
            "https://steamcommunity.com/workshop/filedetails/?id=2717470446",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=2717470446&searchtext=rain",
            "https://steamcommunity.com/sharedfiles/filedetails/?l=german&id=2717470446",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=2717470446#comments",
            " https://STEAMCOMMUNITY.com/sharedfiles/filedetails/?id=2717470446 ",
        )) {
            assertEquals(s, 2717470446L, WorkshopIds.parse(s))
        }
    }

    @Test
    fun rejectsEverythingElse() {
        for (s in listOf(
            "", " ", "0", "-5", "12a", "1.5", "1 2", "99999999999999999999", "123456789012345678901",
            "https://example.com/sharedfiles/filedetails/?id=2717470446",
            "https://steamcommunity.com.evil.example/sharedfiles/filedetails/?id=2717470446",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=abc",
            "https://steamcommunity.com/sharedfiles/filedetails/?xid=2717470446",
            "https://steamcommunity.com/id/someone",
            "javascript:alert(2717470446)",
        )) {
            assertNull(s, WorkshopIds.parse(s))
        }
    }
}
