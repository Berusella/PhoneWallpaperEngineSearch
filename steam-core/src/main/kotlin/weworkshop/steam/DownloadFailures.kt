package weworkshop.steam

import weworkshop.steam.WorkshopDownloader.Result

/**
 * The one place that reads JavaSteam's wording to decide what kind of failure a download had.
 *
 * DepotDownloader 1.8.0 reports most problems as text only: error lines through JavaSteam's
 * logger, or the message of a DepotDownloaderException. The phrases matched here come from
 * javasteam-depotdownloader 1.8.0 (DepotDownloader.kt, Steam3Session.kt):
 *  - "App 431960 (…) is not available from this account." (thrown) and
 *    "Depot 431961 is not available from this account." (logged)          -> [Result.NoAccess]
 *  - "EResult 15 (AccessDenied) while retrieving file details for pubfile …" (thrown),
 *    "requestDepotKey result was AccessDenied" (logged)                     -> [Result.NoAccess]
 *  - "Unable to locate manifest ID for published file …" (logged)           -> [Result.NotFound]
 *  - "EResult 9 (FileNotFound) while retrieving file details …" (thrown),
 *    "getUGCDetails got FileNotFound for …" (logged)                        -> [Result.NotFound]
 *  - anything else                                                          -> [Result.Failed]
 *
 * JavaSteam also raises its own local failures with a file path in the text, as a
 * DepotDownloaderException or a logged line: "Failed to allocate file <path>: …" (:1289, :1392),
 * "Failed to resize file to expected size <path>: …" (:1361), "Error writing file: <message>"
 * (:292), "Failed to create directory for depot …" (:832), "Failed to move files" (:438). They are
 * storage problems ([localText]) and never read as Steam's wording, whatever the path says.
 *
 * The EResult names are matched as whole words: Java's FileNotFoundException and
 * AccessDeniedException (a local file that can't be opened, which the collected log lines
 * name by class) are storage problems, not a missing or forbidden item.
 */
internal object DownloadFailures {
    private val noAccess = listOf(
        Regex("""not available from this account""", RegexOption.IGNORE_CASE),
        Regex("""\bAccessDenied\b""", RegexOption.IGNORE_CASE),
    )
    private val notFound = listOf(
        Regex("""Unable to locate manifest""", RegexOption.IGNORE_CASE),
        Regex("""\bFileNotFound\b""", RegexOption.IGNORE_CASE),
    )

    private val localText = Regex(
        """Failed to (allocate file|resize file to expected size|create directory|move files)|Error writing file""",
    )

    /** The kind of failure one line of Steam's (an error JavaSteam logged, or an exception's description) stands for. */
    fun fromSteamText(text: String): Result.Failure = when {
        localText.containsMatchIn(text) -> Result.Failed(text)
        noAccess.any { it.containsMatchIn(text) } -> Result.NoAccess(text)
        notFound.any { it.containsMatchIn(text) } -> Result.NotFound(text)
        else -> Result.Failed(text)
    }

    /**
     * The failure for an exception that ended the download. Local problems (the bookkeeping,
     * memory, files on the phone) are never read as Steam's wording.
     */
    fun of(e: Throwable): Result.Failure {
        val detail = WorkshopDownloader.describeFailure(e)
        return if (isLocal(e)) Result.Failed(detail) else fromSteamText(detail)
    }

    private fun isLocal(e: Throwable) = DownloadBookkeeping.isBookkeepingError(e) || e is OutOfMemoryError ||
        e is java.io.IOException || e.javaClass.name.startsWith("okio.")
}
