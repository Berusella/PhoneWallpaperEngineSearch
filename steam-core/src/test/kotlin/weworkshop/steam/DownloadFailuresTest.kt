package weworkshop.steam

import `in`.dragonbra.javasteam.depotdownloader.DepotDownloaderException
import org.junit.Assert.assertEquals
import org.junit.Test
import weworkshop.steam.WorkshopDownloader.Result
import java.io.FileNotFoundException
import java.nio.file.AccessDeniedException

/**
 * What each JavaSteam 1.8.0 message means. The sentences are built the way DepotDownloader.kt
 * and Steam3Session.kt build them (made-up ids); if a JavaSteam update rewords one, update the
 * sentence here and the pattern in [DownloadFailures] together.
 */
class DownloadFailuresTest {
    private fun kind(text: String) = DownloadFailures.fromSteamText(text)

    @Test
    fun noAccessWording() {
        listOf(
            "Depot 431961 is not available from this account.",
            "DepotDownloaderException: App 431960 (Wallpaper Engine) is not available from this account.",
            "DepotDownloaderException: EResult 15 (AccessDenied) while retrieving file details for pubfile 123.",
            "requestDepotKey result was AccessDenied",
        ).forEach { assertEquals(it, Result.NoAccess(it), kind(it)) }
    }

    @Test
    fun notFoundWording() {
        listOf(
            "Unable to locate manifest ID for published file 123",
            "DepotDownloaderException: EResult 9 (FileNotFound) while retrieving file details for pubfile 123.",
            "getUGCDetails got FileNotFound for 456",
        ).forEach { assertEquals(it, Result.NotFound(it), kind(it)) }
    }

    @Test
    fun otherSteamErrorsAreFailedWithTheTextAsDetail() {
        listOf(
            "Published file 123 has unsupported file type Art. Skipping file",
            "DepotDownloaderException: EResult 2 (Fail) while retrieving file details for pubfile 123.",
            "Encountered 404 for depot manifest 431961 789. Aborting.",
        ).forEach { assertEquals(it, Result.Failed(it), kind(it)) }
    }

    /** Java's file exceptions in a collected log line are storage problems, not Steam's EResults (real bug before). */
    @Test
    fun javaFileExceptionNamesAreNotSteamResults() {
        val a = "Error writing file: /x/scene.pkg (Permission denied) / FileNotFoundException: /x/scene.pkg (Permission denied)"
        val b = "Failed to create directory for depot 431961, app 431960 / AccessDeniedException: /x"
        assertEquals(Result.Failed(a), kind(a))
        assertEquals(Result.Failed(b), kind(b))
    }

    /** JavaSteam's own local failures carry a file path; a path that spells an EResult must not decide the kind. */
    @Test
    fun localFailuresWithAPathAreFailed() {
        listOf(
            "Failed to allocate file /x/FileNotFound/scene.pkg: No space left on device",
            "Failed to resize file to expected size /x/AccessDenied.html: No space left on device",
            "Error downloading item 431960: Failed to allocate file /x/FileNotFound.html: No space left on device",
            "Error writing file: /x/AccessDenied.pkg (No space left on device)",
        ).forEach { assertEquals(it, Result.Failed(it), kind(it)) }
        val e = DepotDownloaderException("Failed to allocate file /x/FileNotFound.html: No space left on device")
        assertEquals(Result.Failed("DepotDownloaderException: ${e.message}"), DownloadFailures.of(e))
    }

    @Test
    fun exceptions() {
        assertEquals(
            Result.NoAccess("DepotDownloaderException: App 431960 (Wallpaper Engine) is not available from this account."),
            DownloadFailures.of(DepotDownloaderException("App 431960 (Wallpaper Engine) is not available from this account.")),
        )
        assertEquals(
            Result.NotFound("DepotDownloaderException: EResult 9 (FileNotFound) while retrieving file details for pubfile 123."),
            DownloadFailures.of(DepotDownloaderException("EResult 9 (FileNotFound) while retrieving file details for pubfile 123.")),
        )
        // Local file errors stay Failed, whatever their text says.
        assertEquals(Result.Failed("a file could not be read or written: FileNotFoundException"), DownloadFailures.of(FileNotFoundException()))
        assertEquals(Result.Failed("a file could not be read or written: AccessDeniedException"), DownloadFailures.of(AccessDeniedException(null)))
        assertEquals(Result.Failed("the app ran out of memory"), DownloadFailures.of(OutOfMemoryError()))
        assertEquals(Result.Failed("IllegalStateException: boom"), DownloadFailures.of(IllegalStateException("boom")))
    }

    /** The details are log lines (app log, CLI "RESULT: FAILED …"); their wording stays as it was. */
    @Test
    fun detailLines() {
        assertEquals("no progress for 120s (last error: Timeout)", Result.Stalled(120, "Timeout").detail)
        assertEquals("no progress for 125s", Result.Stalled(125, null).detail)
        assertEquals("cancelled", Result.Cancelled.detail)
    }
}
