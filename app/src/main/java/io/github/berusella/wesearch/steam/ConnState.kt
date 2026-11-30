package io.github.berusella.wesearch.steam

/** The Steam connection as the app sees it (plan section 1). */
sealed interface ConnState {
    /** No connection, and none is being made (the app is in the background, or just started). */
    data object Disconnected : ConnState

    /** Connecting and logging on; [attempt] counts servers tried in this round. */
    data class Connecting(val attempt: Int, val withLogin: Boolean) : ConnState

    /** Logged on anonymously: browsing works, downloads need a sign-in. */
    data object Anonymous : ConnState

    data class SignedIn(val licenses: Int) : ConnState

    /** A password sign-in is running; [step] is what the account screen shows. Browsing continues on the old session. */
    data class SigningIn(val step: SessionState) : ConnState

    /** Steam rejected the saved login (it was deleted); browsing continues anonymously. */
    data class NeedsLogin(val reason: String) : ConnState

    /** Steam can't be reached. [retryAt] (wall clock ms) when a retry is scheduled; the saved login, if any, is kept. */
    data class Offline(val reason: String, val retryAt: Long?, val hasLogin: Boolean) : ConnState
}

/** The live connection only, without the account side: what Browse needs. */
sealed interface LinkState {
    data object Down : LinkState
    data class Connecting(val attempt: Int, val withLogin: Boolean) : LinkState
    data class Up(val user: Boolean, val licenses: Int) : LinkState
    data class Offline(val reason: String, val retryAt: Long?) : LinkState
}

object ConnStates {
    /** Combines the live link with the account side (pure, unit-tested). */
    fun of(link: LinkState, signInStep: SessionState?, needsLogin: String?, hasLogin: Boolean): ConnState = when {
        signInStep != null -> ConnState.SigningIn(signInStep)
        link is LinkState.Up && link.user -> ConnState.SignedIn(link.licenses)
        needsLogin != null -> ConnState.NeedsLogin(needsLogin)
        link is LinkState.Up -> ConnState.Anonymous
        link is LinkState.Connecting -> ConnState.Connecting(link.attempt, link.withLogin)
        link is LinkState.Offline -> ConnState.Offline(link.reason, link.retryAt, hasLogin)
        else -> ConnState.Disconnected
    }

    /** What Settings -> Account shows (the proven prototype screen states). */
    fun account(state: ConnState, hasLogin: Boolean, notice: String?): SessionState = when (state) {
        is ConnState.SigningIn -> state.step
        is ConnState.SignedIn -> SessionState.SignedIn(state.licenses)
        is ConnState.NeedsLogin -> SessionState.SignedOut(state.reason)
        is ConnState.Offline ->
            if (hasLogin) SessionState.Offline(notice ?: "Steam can't be reached right now (${state.reason}). The app keeps trying; tap Retry to try now.")
            else SessionState.SignedOut(notice)
        is ConnState.Connecting ->
            if (state.withLogin) SessionState.Working("Connecting to Steam", interactive = false) else SessionState.SignedOut(notice)
        ConnState.Anonymous, ConnState.Disconnected ->
            // A saved login that isn't in use (logging on with it failed for a passing reason).
            if (hasLogin) SessionState.Offline(notice ?: "A login is saved but not in use right now. Tap Retry to sign in with it.")
            else SessionState.SignedOut(notice)
    }
}
