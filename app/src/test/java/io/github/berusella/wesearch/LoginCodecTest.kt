package io.github.berusella.wesearch

import io.github.berusella.wesearch.log.JavaSteamLogFilter
import io.github.berusella.wesearch.steam.AuthMessages
import io.github.berusella.wesearch.steam.LoginCodec
import io.github.berusella.wesearch.steam.SavedLogin
import `in`.dragonbra.javasteam.enums.EResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginCodecTest {
    @Test
    fun roundTrip() {
        val login = SavedLogin("someone", "not-a-real-token")
        assertEquals(login, LoginCodec.decode(LoginCodec.encode(login)))
    }

    @Test
    fun rejectsGarbageAndTrailingBytes() {
        assertNull(LoginCodec.decode(ByteArray(0)))
        assertNull(LoginCodec.decode(byteArrayOf(0, 0, 0, 2, 0, 1, 65, 0, 1, 66)))
        assertNull(LoginCodec.decode(LoginCodec.encode(SavedLogin("a1", "b1")) + 0))
    }

    @Test
    fun toStringHidesEverything() {
        val s = SavedLogin("someone", "secret-token").toString()
        assertFalse(s.contains("someone"))
        assertFalse(s.contains("secret"))
    }

    @Test
    fun javaSteamLogFilter() {
        val dd = "in.dragonbra.javasteam.depotdownloader.DepotDownloader"
        assertTrue(JavaSteamLogFilter.accept("in.dragonbra.javasteam.steam.Anything", "boom", isError = true))
        assertTrue(JavaSteamLogFilter.accept(dd, "Downloading depot 431960 manifest", isError = false))
        assertFalse(JavaSteamLogFilter.accept(dd, "Downloading chunk abc from x", isError = false))
        assertFalse(JavaSteamLogFilter.accept(dd, "12.50% /storage/x.mp4", isError = false))
        assertFalse(JavaSteamLogFilter.accept("in.dragonbra.javasteam.networking.steam3.Conn", "packet", isError = false))
        assertTrue(JavaSteamLogFilter.accept("in.dragonbra.javasteam.util.crypto.CryptoHelper", "Using security provider: BC", false))
    }

    @Test
    fun authMessages() {
        assertEquals("wrong username or password", AuthMessages.describe(EResult.InvalidPassword, "x"))
        assertEquals("fallback", AuthMessages.describe(null, "fallback"))
        assertTrue(EResult.TryAnotherCM in AuthMessages.TRANSIENT)
    }
}
