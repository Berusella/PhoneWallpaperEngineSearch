package io.github.berusella.wesearch.logic

/** The one app-wide line above the tabs' content, or none. */
enum class GlobalBanner { OFFLINE, STEAM_UNREACHABLE, SIGN_IN_AGAIN }

/** Which tab is showing, for the banner's wording. */
enum class BannerTab { BROWSE, FAVORITES, DOWNLOADS }

/**
 * Which banner the tabs show (a pure decision table, unit-tested):
 *
 * | reach             | saved login rejected | signing in | banner            |
 * |-------------------|----------------------|------------|-------------------|
 * | NO_NETWORK        | any                  | any        | OFFLINE           |
 * | STEAM_UNREACHABLE | any                  | any        | STEAM_UNREACHABLE |
 * | ONLINE            | yes                  | no         | SIGN_IN_AGAIN     |
 * | ONLINE            | yes                  | yes        | none              |
 * | ONLINE            | no                   | any        | none              |
 *
 * Offline wins because signing in can't work without a connection. Someone who never signed in
 * sees nothing here (browsing is anonymous); Downloads keeps its own "Downloads paused" banner
 * for that, which is hidden only while SIGN_IN_AGAIN shows so the tab never has two.
 */
object Banners {
    fun global(reach: Reach, tokenRejected: Boolean, signingIn: Boolean): GlobalBanner? = when {
        reach == Reach.NO_NETWORK -> GlobalBanner.OFFLINE
        reach == Reach.STEAM_UNREACHABLE -> GlobalBanner.STEAM_UNREACHABLE
        tokenRejected && !signingIn -> GlobalBanner.SIGN_IN_AGAIN
        else -> null
    }

    /** Downloads' own "Downloads paused, sign in" banner. */
    fun downloadsPaused(paused: Boolean, global: GlobalBanner?): Boolean = paused && global != GlobalBanner.SIGN_IN_AGAIN

    /** The banner's words and its one action. */
    data class Copy(val text: String, val action: String)

    fun copy(b: GlobalBanner, tab: BannerTab): Copy = when (b) {
        GlobalBanner.OFFLINE -> Copy(
            if (tab == BannerTab.DOWNLOADS) "Offline. Downloads wait for the connection." else "Offline. Showing saved results.",
            "Retry",
        )
        GlobalBanner.STEAM_UNREACHABLE -> Copy(
            if (tab == BannerTab.DOWNLOADS) "Can't reach Steam. Downloads wait for it." else "Can't reach Steam. Showing saved results.",
            "Retry",
        )
        GlobalBanner.SIGN_IN_AGAIN -> Copy("Your Steam sign-in expired.", "Sign in again")
    }
}
