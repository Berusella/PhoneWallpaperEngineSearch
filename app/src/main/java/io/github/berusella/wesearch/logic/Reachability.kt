package io.github.berusella.wesearch.logic

/** Whether the app can talk to Steam right now, as the banners and the queue see it. */
enum class Reach {
    ONLINE,

    /** The phone has no network (airplane mode, no Wi-Fi or data). */
    NO_NETWORK,

    /** The phone has a network, but Steam did not answer after several servers. */
    STEAM_UNREACHABLE,
}

/**
 * The offline state as a small reducer over two event sources: Android's default-network
 * callback and the Steam link. Steam-side failures are remembered until the link is up again
 * or a new network appears (which gives Steam a fresh chance), so a short "Connecting" between
 * retries does not make the banner flicker.
 */
data class NetState(val network: Boolean = true, val steamFailing: Boolean = false, val reason: String? = null) {
    val reach: Reach
        get() = when {
            !network -> Reach.NO_NETWORK
            steamFailing -> Reach.STEAM_UNREACHABLE
            else -> Reach.ONLINE
        }

    sealed interface Event {
        data object NetworkAvailable : Event
        data object NetworkLost : Event

        /** Connecting failed on every server tried; [reason] in plain words. */
        data class SteamFailed(val reason: String) : Event

        /** Logged on (anonymous or signed in). */
        data object SteamUp : Event

        /** Connecting or idle: says nothing new about reachability. */
        data object SteamOther : Event
    }

    fun reduce(e: Event): NetState = when (e) {
        Event.NetworkAvailable -> copy(network = true, steamFailing = false, reason = null)
        Event.NetworkLost -> copy(network = false)
        is Event.SteamFailed -> copy(steamFailing = true, reason = e.reason)
        Event.SteamUp -> copy(network = true, steamFailing = false, reason = null)
        Event.SteamOther -> this
    }
}
