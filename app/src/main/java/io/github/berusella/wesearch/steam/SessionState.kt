package io.github.berusella.wesearch.steam

/** What the Steam part of the screen shows. */
sealed interface SessionState {
    /** No usable login. [notice] explains why, e.g. after a failed sign-in. */
    data class SignedOut(val notice: String? = null) : SessionState

    /** A step is in progress. [interactive] is true for the password sign-in, which keeps a foreground service. */
    data class Working(val step: String, val interactive: Boolean) : SessionState

    /**
     * Waiting for the user to approve the sign-in in the Steam mobile app ([emailLink]: by the
     * link in Steam's email). [codeKind] is set when a code would work as well.
     */
    data class AwaitingApproval(val codeKind: CodeKind?, val emailLink: Boolean = false) : SessionState

    /** Waiting for a Steam Guard code. [emailHint] is the address hint Steam sends for email codes. */
    data class AwaitingCode(val kind: CodeKind, val emailHint: String?, val previousWrong: Boolean) : SessionState

    data class SignedIn(val licenses: Int) : SessionState

    /** A login is saved but signing in with it failed for a reason that may pass (network, Steam busy). */
    data class Offline(val message: String) : SessionState
}

enum class CodeKind { DEVICE, EMAIL }

/** One line for the foreground notification, or null when nothing needs to stay alive. */
data class ForegroundStatus(val title: String, val text: String, val fraction: Float?) {
    companion object {
        fun from(session: SessionState, download: io.github.berusella.wesearch.download.DownloadState): ForegroundStatus? {
            if (download is io.github.berusella.wesearch.download.DownloadState.Running) {
                val pct = download.fraction?.let { " ${(it * 100).toInt()}%" } ?: ""
                return ForegroundStatus("Downloading ${download.itemId}", download.stage + pct, download.fraction)
            }
            return when (session) {
                is SessionState.Working -> if (session.interactive) ForegroundStatus("Signing in to Steam", session.step, null) else null
                is SessionState.AwaitingApproval -> ForegroundStatus(
                    "Signing in to Steam",
                    if (session.emailLink) "Open the link in Steam's email" else "Approve the sign-in in the Steam app",
                    null,
                )
                is SessionState.AwaitingCode -> ForegroundStatus("Signing in to Steam", "Enter the Steam Guard code", null)
                else -> null
            }
        }
    }
}
