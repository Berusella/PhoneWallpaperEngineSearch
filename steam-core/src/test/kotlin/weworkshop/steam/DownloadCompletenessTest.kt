package weworkshop.steam

import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import `in`.dragonbra.javasteam.util.Adler32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/** The partial-download check (synthetic files; no Steam). */
class DownloadCompletenessTest {
    @get:Rule val tmp = TemporaryFolder()

    private val content = ByteArray(3000) { (it * 7 + 1).toByte() }

    /** A manifest entry for [content] in three chunks of 1000 bytes, with JavaSteam's Adler-32. */
    private fun fileData(name: String = "scene.pkg"): FileData {
        val f = FileData(fileName = name, totalSize = content.size.toLong())
        for (i in 0 until 3) {
            val part = content.copyOfRange(i * 1000, i * 1000 + 1000)
            f.chunks += ChunkData(
                chunkID = byteArrayOf(i.toByte()),
                checksum = Adler32.calculate(part),
                offset = i * 1000L,
                compressedLength = 1000,
                uncompressedLength = 1000,
            )
        }
        return f
    }

    @Test
    fun completeFilePasses() {
        val dir = tmp.newFolder("item")
        File(dir, "scene.pkg").writeBytes(content)
        val r = DownloadCompleteness.verifyFiles(dir, listOf(fileData()), checksums = true)
        assertEquals(DownloadCompleteness.Outcome.Complete(1, true), r)
    }

    @Test
    fun preAllocatedFileWithAHoleFailsOnlyTheChecksumCheck() {
        // Full size on disk, as DepotDownloader pre-allocates it, but the middle chunk never arrived.
        val dir = tmp.newFolder("item")
        val partial = content.copyOf().also { java.util.Arrays.fill(it, 1000, 2000, 0) }
        File(dir, "scene.pkg").writeBytes(partial)
        assertTrue(DownloadCompleteness.verifyFiles(dir, listOf(fileData()), checksums = false) is DownloadCompleteness.Outcome.Complete)
        val r = DownloadCompleteness.verifyFiles(dir, listOf(fileData()), checksums = true)
        assertTrue(r.toString(), r is DownloadCompleteness.Outcome.Incomplete)
        assertTrue(r.toString(), (r as DownloadCompleteness.Outcome.Incomplete).why.contains("scene.pkg"))
    }

    @Test
    fun missingOrShortFilesFailWithoutChecksums() {
        val dir = tmp.newFolder("item")
        File(dir, "a.pkg").writeBytes(content.copyOf(10))
        val r = DownloadCompleteness.verifyFiles(dir, listOf(fileData("a.pkg"), fileData("b.pkg")), checksums = false)
        assertEquals(DownloadCompleteness.Outcome.Incomplete("2 of 2 files are not complete (a.pkg: 10 of 3000 bytes and 1 more)"), r)
    }

    @Test
    fun cancelStopsTheCheck() {
        val dir = tmp.newFolder("item")
        File(dir, "scene.pkg").writeBytes(content)
        assertEquals(
            DownloadCompleteness.Outcome.Cancelled,
            DownloadCompleteness.verifyFiles(dir, listOf(fileData()), checksums = true) { true },
        )
    }

    @Test
    fun noRecordedDepotIsIncomplete() {
        val dir = tmp.newFolder("item")
        File(dir, "scene.pkg").writeBytes(content)
        assertTrue(DownloadCompleteness.check(dir, checksums = false) is DownloadCompleteness.Outcome.Incomplete)
        // A run that started and was cut off records the depot as not installed (Long.MAX_VALUE).
        File(dir, ".DepotDownloader").mkdirs()
        File(dir, ".DepotDownloader/depot.config").writeText("""{"installedManifestIDs":{"431960":9223372036854775807}}""")
        assertTrue(DownloadCompleteness.check(dir, checksums = false) is DownloadCompleteness.Outcome.Incomplete)
    }

    @Test
    fun readsTheRecordedManifestWithJavaSteamsCode() {
        val dir = tmp.newFolder("item")
        File(dir, "scene.pkg").writeBytes(content)
        val cfg = File(dir, ".DepotDownloader").apply { mkdirs() }
        File(cfg, "depot.config").writeText("""{"installedManifestIDs":{"431960":1234}}""")
        val m = DepotManifest().apply {
            depotID = 431960
            manifestGID = 1234
            files.add(fileData().apply { fileNameHash = ByteArray(20); fileHash = ByteArray(20) })
        }
        val path = File(cfg, "431960_1234.manifest")
        m.saveToFile(path.path)
        File(path.path + ".sha").writeBytes(MessageDigest.getInstance("SHA-1").digest(path.readBytes()))
        assertEquals(DownloadCompleteness.Outcome.Complete(1, true), DownloadCompleteness.check(dir, checksums = true))
        // A hole in the middle chunk is found through the same manifest.
        File(dir, "scene.pkg").writeBytes(content.copyOf().also { java.util.Arrays.fill(it, 1000, 2000, 0) })
        assertTrue(DownloadCompleteness.check(dir, checksums = true) is DownloadCompleteness.Outcome.Incomplete)
        // Without the cached manifest the check can't confirm anything.
        path.delete()
        assertTrue(DownloadCompleteness.check(dir, checksums = false) is DownloadCompleteness.Outcome.Incomplete)
    }
}
