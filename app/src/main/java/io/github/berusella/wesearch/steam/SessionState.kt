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
