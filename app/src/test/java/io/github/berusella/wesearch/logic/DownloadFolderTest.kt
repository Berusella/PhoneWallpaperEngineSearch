package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** check_download_dir's rules on real temp folders: a fake shared storage root and app-private dirs. */
class DownloadFolderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var shared: File
    private lateinit var private: File

    @Before
    fun setUp() {
        shared = File(tmp.root, "storage/emulated/0").apply { mkdirs() }
        File(shared, "Download").mkdirs()
        private = File(tmp.root, "data/user/0/io.github.berusella.wesearch/files").apply { mkdirs() }
    }

    private fun check(path: String, create: Boolean = true) = DownloadFolder.check(path, shared, listOf(private), create)

    private fun problem(path: String): String = (check(path) as DownloadFolder.Result.Problem).message

    @Test
    fun aNewFolderInSharedStorageIsCreatedAndWritten() {
        val r = check("${shared.path}/Download/WE-Workshop")
        assertTrue(r is DownloadFolder.Result.Ok)
        val dir = (r as DownloadFolder.Result.Ok).dir
        assertTrue(dir.isDirectory)
        // The write test leaves nothing behind.
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun spacesAroundThePathAreIgnored() {
        assertTrue(check("  ${shared.path}/Download/WE  ") is DownloadFolder.Result.Ok)
    }

    @Test
    fun onlyTheLastComponentIsCreated() {
        val p = problem("${shared.path}/Download/missing/WE-Workshop")
        assertTrue(p, p.contains("does not exist"))
        assertFalse(File(shared, "Download/missing").exists())
    }

    @Test
    fun withoutCreateNothingIsMade() {
        assertTrue(check("${shared.path}/Download/Later", create = false) is DownloadFolder.Result.Ok)
        assertFalse(File(shared, "Download/Later").exists())
    }

    @Test
    fun emptyRelativeAndBrokenPathsAreRefused() {
        assertTrue(problem("   ").contains("Enter a folder"))
        assertTrue(problem("Download/WE").contains("full path"))
        assertTrue(problem("${shared.path}/Down\u0000load").contains("not a valid"))
    }

    @Test
    fun theFilesystemRootAndTheTopOfSharedStorageAreRefused() {
        assertTrue(problem("/").contains("filesystem root"))
        assertTrue(problem(shared.path).contains("not its top level"))
        assertTrue(problem("${shared.path}/").contains("not its top level"))
    }

    @Test
    fun traversalOutOfSharedStorageIsCaught() {
        val p = problem("${shared.path}/Download/../../../outside")
        assertTrue(p, p.contains("Only folders in shared storage"))
        // .. that stays inside is fine.
        assertTrue(check("${shared.path}/Download/../Pictures") is DownloadFolder.Result.Ok)
    }

    @Test
    fun aSymlinkThatLeadsOutIsCaught() {
        val outside = File(tmp.root, "elsewhere").apply { mkdirs() }
        val link = File(shared, "Download/link")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        val p = problem("${link.path}/WE")
        assertTrue(p, p.contains("Only folders in shared storage"))
        // A symlink into the app's private storage names that instead.
        val link2 = File(shared, "Download/private")
        Files.createSymbolicLink(link2.toPath(), private.toPath())
        assertTrue(problem(link2.path).contains("app-private"))
    }

    @Test
    fun appPrivateStorageIsRefused() {
        assertTrue(problem("${private.path}/WE").contains("app-private"))
        File(shared, "Android/data/some.app/files").mkdirs()
        assertTrue(problem("${shared.path}/Android/data/some.app/files/WE").contains("belong to apps"))
        assertTrue(problem("${shared.path}/Android/obb/x").contains("belong to apps"))
        assertTrue(problem("/data/local/tmp/WE").contains("app-private"))
    }

    @Test
    fun systemFoldersAreRefused() {
        assertTrue(problem("/system/media").contains("system folder"))
        assertTrue(problem("/proc/self").contains("system folder"))
        assertTrue(problem("/dev/null").contains("system folder"))
    }

    @Test
    fun aFileIsNotAFolder() {
        File(shared, "Download/file.txt").writeText("x")
        assertTrue(problem("${shared.path}/Download/file.txt").contains("is a file"))
    }

    @Test
    fun aFolderThatCantBeWrittenIsRefused() {
        val ro = File(shared, "Download/ro").apply { mkdirs() }
        ro.setWritable(false, false)
        try {
            if (ro.canWrite()) return // running as root: the permission can't be tested here
            assertTrue(problem(ro.path).contains("Can't write"))
        } finally {
            ro.setWritable(true, false)
        }
    }

    @Test
    fun insideMatchesWholeComponentsOnly() {
        assertTrue(DownloadFolder.isInside("/a/b", "/a"))
        assertTrue(DownloadFolder.isInside("/a", "/a/"))
        assertFalse(DownloadFolder.isInside("/ab", "/a"))
    }

    /** Review 1, B-L6: shared storage ignores letter case, so "android/data" is Android/data. */
    @Test
    fun theAndroidRuleIgnoresLetterCase() {
        val root = File("/storage/emulated/0")
        for (p in listOf("/storage/emulated/0/android/data/x", "/storage/emulated/0/ANDROID/obb", "/storage/emulated/0/Android")) {
            assertTrue(p, DownloadFolder.placeProblem(File(p), root)!!.startsWith("Android/data and Android/obb"))
        }
        val priv = File("/storage/emulated/0/Android/data/io.github.berusella.wesearch")
        assertTrue(DownloadFolder.placeProblem(File("/storage/emulated/0/android/DATA/io.github.berusella.wesearch/files"), root, listOf(priv))!!.contains("app-private"))
        assertNull(DownloadFolder.placeProblem(File("/storage/emulated/0/Androids"), root))
        assertNull(DownloadFolder.placeProblem(File("/storage/emulated/0/Download/WE-Workshop"), root))
    }
}
