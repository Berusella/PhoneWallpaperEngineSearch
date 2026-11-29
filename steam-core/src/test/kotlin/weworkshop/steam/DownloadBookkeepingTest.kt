package weworkshop.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotConfigStore
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class DownloadBookkeepingTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 19 arbitrary bytes standing in for another tool's binary depot.config (not anyone's real file). */
    private val foreignConfig = byteArrayOf(
        0x5b, 0x0f, 0xa3.toByte(), 0x11, 0x00, 0x7e, 0xc4.toByte(), 0x29, 0x3d, 0x90.toByte(),
        0x01, 0xee.toByte(), 0x42, 0x6b, 0x00, 0xd7.toByte(), 0x18, 0x77, 0x00,
    )

    /** An item folder like the one the other tool left: content, its bookkeeping, a marker file. */
    private fun itemDir(depotConfig: ByteArray?): File {
        val dir = tmp.newFolder("2717470446")
        File(dir, "video.mp4").writeBytes(ByteArray(1000) { it.toByte() })
        File(dir, "project.json").writeText("""{"title":"x"}""")
        File(dir, ".we-browser.json").writeText("{}")
        val cfg = File(dir, ".DepotDownloader").apply { mkdirs() }
        File(cfg, "staging").mkdirs()
        if (depotConfig != null) File(cfg, "depot.config").writeBytes(depotConfig)
        return dir
    }

    @Test
    fun foreignBinaryDepotConfigIsMovedAsideAndContentStays() {
        assertEquals(19, foreignConfig.size)
        val dir = itemDir(foreignConfig)
        val c = DownloadBookkeeping.check(dir)
        assertTrue(c.toString(), c is DownloadBookkeeping.Check.Unusable && c.why.contains("another tool"))

        val line = DownloadBookkeeping.prepare(dir)
        assertNotNull(line)
        assertTrue(line!!, line.contains("moved it to .DepotDownloader.old/"))
        assertFalse(File(dir, ".DepotDownloader").exists())
        assertTrue(File(dir, ".DepotDownloader.old/depot.config").readBytes().contentEquals(foreignConfig))
        assertEquals(1000L, File(dir, "video.mp4").length())
        assertTrue(File(dir, "project.json").exists())
        assertTrue(File(dir, ".we-browser.json").exists())
        // Afterwards JavaSteam's own loader is happy (no file = fresh state).
        assertEquals(DownloadBookkeeping.Check.Clean, DownloadBookkeeping.check(dir))
        DepotConfigStore.loadFromFile(File(dir, ".DepotDownloader/depot.config").toOkioPath())
    }

    @Test
    fun thisIsExactlyTheFailureJavaSteamHadWithoutTheCheck() {
        val dir = itemDir(foreignConfig)
        val e = runCatching { DepotConfigStore.loadFromFile(File(dir, ".DepotDownloader/depot.config").toOkioPath()) }
            .exceptionOrNull()
        assertNotNull("JavaSteam should refuse the binary file", e)
        assertTrue(e!!.javaClass.name, e.javaClass.name.startsWith("kotlinx.serialization.json"))
        assertTrue(DownloadBookkeeping.isBookkeepingError(e))
        assertTrue(WorkshopDownloader.describeFailure(e).contains("bookkeeping"))
        assertFalse(DownloadBookkeeping.isBookkeepingError(java.io.IOException("No space left on device")))
    }

    @Test
    fun emptyOrCutOffJsonOfJavaSteamItselfIsRecovered() {
        for ((name, bytes) in listOf(
            "empty" to ByteArray(0),
            "cut off" to """{
  "installedManifestIDs": {
    "431960": 31523""".toByteArray(),
            "wrong shape" to """{"installedManifestIDs": "nope"}""".toByteArray(),
        )) {
            val dir = itemDir(bytes)
            assertTrue(name, DownloadBookkeeping.check(dir) is DownloadBookkeeping.Check.Unusable)
            assertNotNull(name, DownloadBookkeeping.prepare(dir))
            assertEquals(name, DownloadBookkeeping.Check.Clean, DownloadBookkeeping.check(dir))
            dir.deleteRecursively()
        }
    }

    @Test
    fun validJavaSteamBookkeepingIsLeftAlone() {
        val json = """
            {
                "installedManifestIDs": {
                    "431960": 3152308606381350624
                }
            }
        """.trimIndent().toByteArray()
        val dir = itemDir(json)
        assertEquals(DownloadBookkeeping.Check.Ok, DownloadBookkeeping.check(dir))
        assertNull(DownloadBookkeeping.prepare(dir))
        assertTrue(File(dir, ".DepotDownloader/depot.config").readBytes().contentEquals(json))
    }

    @Test
    fun noBookkeepingIsClean() {
        val dir = tmp.newFolder("fresh")
        assertEquals(DownloadBookkeeping.Check.Clean, DownloadBookkeeping.check(dir))
        File(dir, ".DepotDownloader/staging").mkdirs()
        assertEquals(DownloadBookkeeping.Check.Clean, DownloadBookkeeping.check(dir))
    }

    @Test
    fun unreadableCachedManifestWithMatchingChecksumIsRecovered() {
        val dir = itemDir(null)
        val m = File(dir, ".DepotDownloader/431960_1.manifest")
        m.writeBytes(ByteArray(64) { (it * 7).toByte() })
        File(m.path + ".sha").writeBytes(MessageDigest.getInstance("SHA-1").digest(m.readBytes()))
        val c = DownloadBookkeeping.check(dir)
        assertTrue(c.toString(), c is DownloadBookkeeping.Check.Unusable && c.why.contains("431960_1.manifest"))
    }

    @Test
    fun cachedManifestWithWrongChecksumIsIgnoredLikeJavaSteamDoes() {
        val dir = itemDir(null)
        val m = File(dir, ".DepotDownloader/431960_1.manifest")
        m.writeBytes(ByteArray(64))
        File(m.path + ".sha").writeBytes(ByteArray(20))
        assertEquals(DownloadBookkeeping.Check.Ok, DownloadBookkeeping.check(dir))
    }

    @Test
    fun olderBackupIsReplaced() {
        val dir = itemDir(foreignConfig)
        File(dir, ".DepotDownloader.old").mkdirs()
        File(dir, ".DepotDownloader.old/stale").writeText("old")
        DownloadBookkeeping.prepare(dir)
        assertFalse(File(dir, ".DepotDownloader.old/stale").exists())
        assertTrue(File(dir, ".DepotDownloader.old/depot.config").exists())
    }

    @Test
    fun contentFilesSkipHiddenTopLevelEntriesOnly() {
        val dir = itemDir(foreignConfig)
        File(dir, "materials/.keep").apply { parentFile.mkdirs(); writeText("") }
        DownloadBookkeeping.prepare(dir)
        val names = WorkshopDownloader.contentFiles(dir).map { it.relativeTo(dir).path }.sorted()
        assertEquals(listOf("materials/.keep", "project.json", "video.mp4"), names)
    }
}
