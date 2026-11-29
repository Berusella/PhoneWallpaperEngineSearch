package io.github.berusella.wesearch

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.steam.SavedLogin
import io.github.berusella.wesearch.steam.TokenStore
import io.github.berusella.wesearch.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import weworkshop.steam.CryptoCheck
import weworkshop.steam.SteamSession
import weworkshop.steam.ZstdCheck

/**
 * Runs on a CI emulator, inside the app's own process (same Application, same provider
 * setup): launches the UI, checks zstd and crypto, round-trips the Keystore token store with
 * a dummy value, and does an anonymous Steam connect + logon. No account is involved.
 * Results go to logcat under the tag WeSmoke, which the CI job prints.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    private fun say(msg: String) = Log.i("WeSmoke", msg)

    @Test
    fun appLaunchesAndShowsLog() {
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(3000)
        }
        val lines = AppLog.lines.value
        lines.forEach { say("applog: $it") }
        assertTrue("app log is empty", lines.isNotEmpty())
        assertTrue("crypto setup line missing", lines.any { it.contains("crypto: ") })
    }

    @Test
    fun zstdAndCryptoWork() {
        val zstd = ZstdCheck.problem()
        say("zstd self-test: ${zstd ?: "OK"}")
        assertNull(zstd)
        val crypto = CryptoCheck.problem()
        say("crypto self-test: ${crypto ?: "OK"}; ${CryptoCheck.describeProvider()}")
        assertNull(crypto)
        assertTrue(CryptoCheck.describeProvider().startsWith("BC = org.bouncycastle.jce.provider.BouncyCastleProvider"))
    }

    @Test
    fun keystoreTokenStoreRoundTrip() {
        val ctx = ApplicationProvider.getApplicationContext<WeApp>()
        val store = TokenStore(ctx, fileName = "smoke-login.bin", keyAlias = "smoke_test_key")
        try {
            val dummy = SavedLogin("smoke-test-account", "not-a-real-token")
            store.save(dummy)
            assertEquals(dummy, store.load())
            say("keystore token store round trip: OK")
        } finally {
            store.delete()
        }
        assertTrue(!store.exists())
    }

    @Test
    fun anonymousSteamLogon() {
        val start = System.nanoTime()
        SteamSession { say("steam: $it") }.use { s ->
            s.connect(timeoutSec = 60)
            val r = s.logOnAnonymous(timeoutSec = 60)
            val ms = (System.nanoTime() - start) / 1_000_000
            say("anonymous logon: ${r.describe} in $ms ms")
            assertTrue("anonymous logon failed: ${r.describe}", r.ok)
            assertTrue(s.isLoggedOn)
        }
    }
}
