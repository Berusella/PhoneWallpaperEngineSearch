package io.github.berusella.wesearch.logic

import io.github.berusella.wesearch.logic.NetState.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAndBannersTest {
    private fun run(vararg events: Event) = events.fold(NetState()) { s, e -> s.reduce(e) }

    @Test
    fun startsOnline() = assertEquals(Reach.ONLINE, NetState().reach)

    @Test
    fun losingTheNetworkIsOfflineWhateverSteamSays() {
        assertEquals(Reach.NO_NETWORK, run(Event.NetworkLost).reach)
        assertEquals(Reach.NO_NETWORK, run(Event.NetworkLost, Event.SteamFailed("no internet connection")).reach)
        assertEquals(Reach.NO_NETWORK, run(Event.SteamFailed("x"), Event.NetworkLost).reach)
    }

    @Test
    fun steamFailingWithANetworkIsUnreachableUntilTheLinkIsUp() {
        val s = run(Event.SteamFailed("no answer in time"))
        assertEquals(Reach.STEAM_UNREACHABLE, s.reach)
        assertEquals("no answer in time", s.reason)
        // Connecting between retries changes nothing (no flicker).
        assertEquals(Reach.STEAM_UNREACHABLE, s.reduce(Event.SteamOther).reach)
        assertEquals(Reach.ONLINE, s.reduce(Event.SteamUp).reach)
    }

    @Test
    fun aNewNetworkGivesSteamAFreshChance() {
        val s = run(Event.NetworkLost, Event.SteamFailed("no internet connection"), Event.NetworkAvailable)
        assertEquals(Reach.ONLINE, s.reach)
        assertNull(s.reason)
    }

    @Test
    fun theLinkBeingUpMeansThereIsANetwork() {
        assertEquals(Reach.ONLINE, run(Event.NetworkLost, Event.SteamUp).reach)
    }

    @Test
    fun bannerTable() {
        // reach, rejected, signing in -> banner
        val rows = listOf(
            Triple(Reach.NO_NETWORK, false, false) to GlobalBanner.OFFLINE,
            Triple(Reach.NO_NETWORK, true, false) to GlobalBanner.OFFLINE,
            Triple(Reach.NO_NETWORK, true, true) to GlobalBanner.OFFLINE,
            Triple(Reach.STEAM_UNREACHABLE, false, false) to GlobalBanner.STEAM_UNREACHABLE,
            Triple(Reach.STEAM_UNREACHABLE, true, false) to GlobalBanner.STEAM_UNREACHABLE,
            Triple(Reach.ONLINE, true, false) to GlobalBanner.SIGN_IN_AGAIN,
            Triple(Reach.ONLINE, true, true) to null,
            Triple(Reach.ONLINE, false, false) to null,
            Triple(Reach.ONLINE, false, true) to null,
        )
        for ((input, expected) in rows) {
            assertEquals(input.toString(), expected, Banners.global(input.first, input.second, input.third))
        }
    }

    @Test
    fun downloadsKeepsItsOwnPausedBannerExceptUnderSignInAgain() {
        assertTrue(Banners.downloadsPaused(paused = true, global = null))
        assertTrue(Banners.downloadsPaused(paused = true, global = GlobalBanner.OFFLINE))
        assertFalse(Banners.downloadsPaused(paused = true, global = GlobalBanner.SIGN_IN_AGAIN))
        assertFalse(Banners.downloadsPaused(paused = false, global = null))
    }

    @Test
    fun copyIsPlainAndFitsTheTab() {
        assertEquals("Offline. Showing saved results.", Banners.copy(GlobalBanner.OFFLINE, BannerTab.BROWSE).text)
        assertEquals("Offline. Downloads wait for the connection.", Banners.copy(GlobalBanner.OFFLINE, BannerTab.DOWNLOADS).text)
        assertEquals("Sign in again", Banners.copy(GlobalBanner.SIGN_IN_AGAIN, BannerTab.FAVORITES).action)
        for (b in GlobalBanner.entries) for (t in BannerTab.entries) {
            val c = Banners.copy(b, t)
            assertFalse(c.text.contains('!'))
            assertFalse(c.action.contains('!'))
        }
    }
}
