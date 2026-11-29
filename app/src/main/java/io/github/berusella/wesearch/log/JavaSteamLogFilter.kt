package io.github.berusella.wesearch.log

/**
 * Decides which JavaSteam log lines reach the app log. Errors always do. Debug lines only
 * from DepotDownloader (depot, manifest and file steps) and CryptoHelper (which provider it
 * chose); everything else is chatty protocol detail. Per-chunk and per-file percentage
 * lines are dropped too, the progress bar covers them.
 */
object JavaSteamLogFilter {
    private val PERCENT_LINE = Regex("""^\d+(\.\d+)?% """)

    fun accept(className: String, message: String?, isError: Boolean): Boolean {
        if (isError) return true
        val msg = message?.trim().orEmpty()
        if (msg.isEmpty()) return false
        val fromDepotDownloader = className.startsWith("in.dragonbra.javasteam.depotdownloader")
        val fromCrypto = className == "in.dragonbra.javasteam.util.crypto.CryptoHelper"
        if (!fromDepotDownloader && !fromCrypto) return false
        if (msg.startsWith("Downloading chunk") || PERCENT_LINE.containsMatchIn(msg)) return false
        if (msg.startsWith("Validating") || msg.startsWith("Pre-allocating")) return false
        return true
    }
}
