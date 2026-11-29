package io.github.berusella.wesearch

import io.github.berusella.wesearch.download.WorkshopPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class WorkshopPathsTest {
    @Test
    fun parsesValidIds() {
        assertEquals(2717470446L, WorkshopPaths.parseItemId("2717470446"))
        assertEquals(2717470446L, WorkshopPaths.parseItemId("  2717470446 "))
    }

    @Test
    fun rejectsInvalidIds() {
        for (bad in listOf("", " ", "0", "-5", "12a", "1.5", "99999999999999999999999", "../1", "1 2")) {
            assertNull(bad, WorkshopPaths.parseItemId(bad))
        }
    }

    @Test
    fun buildsItemDir() {
        val dl = File("/storage/emulated/0/Download")
        assertEquals("/storage/emulated/0/Download/WE-Workshop", WorkshopPaths.rootDir(dl).path)
        assertEquals("/storage/emulated/0/Download/WE-Workshop/2717470446", WorkshopPaths.itemDir(dl, 2717470446L).path)
    }

    @Test(expected = IllegalArgumentException::class)
    fun itemDirRejectsNonPositive() {
        WorkshopPaths.itemDir(File("/x"), 0)
    }

    @Test
    fun describesSize() {
        assertEquals("10.0 MB (10,534,712 bytes)", WorkshopPaths.describeSize(10_534_712))
        assertEquals("0.0 MB (0 bytes)", WorkshopPaths.describeSize(0))
    }
}
