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
import kotlinx.coroutines.runBlocking
import weworkshop.steam.CmCatalog
import weworkshop.steam.CryptoCheck
import weworkshop.steam.DownloadBookkeeping
import weworkshop.steam.RecordLine
import weworkshop.steam.SteamSession
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.WorkshopQuery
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

    /** Only definite damage counts as corrupt (the saved login is then deleted); review A-4. */
    @Test
    fun keystoreTokenStoreReportsDefiniteCorruption() {
        val ctx = ApplicationProvider.getApplicationContext<WeApp>()
        val store = TokenStore(ctx, fileName = "smoke-login-2.bin", keyAlias = "smoke_test_key_2")
        val file = java.io.File(ctx.noBackupFilesDir, "smoke-login-2.bin")
        try {
            store.save(SavedLogin("smoke-test-account", "not-a-real-token"))
            val bytes = file.readBytes()
            bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
            file.writeBytes(bytes)
            assertCorrupt { store.load() }
            store.save(SavedLogin("smoke-test-account", "not-a-real-token"))
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("smoke_test_key_2")
            assertCorrupt { store.load() }
            file.writeBytes(byteArrayOf(3, 1, 2))
            assertCorrupt { store.load() }
            say("keystore token store corruption checks: OK")
        } finally {
            store.delete()
        }
    }

    private fun assertCorrupt(block: () -> Unit) {
        try {
            block()
            throw AssertionError("expected CorruptLoginException")
        } catch (_: io.github.berusella.wesearch.steam.CorruptLoginException) {
        }
    }

    /**
     * The download pre-flight on a folder another tool left behind: content files plus a
     * binary .DepotDownloader/depot.config (19 arbitrary bytes) that JavaSteam can't parse.
     */
    @Test
    fun downloadPreflightRecoversForeignBookkeeping() {
        val ctx = ApplicationProvider.getApplicationContext<WeApp>()
        val dir = java.io.File(ctx.cacheDir, "smoke-item/2717470446")
        dir.deleteRecursively()
        java.io.File(dir, ".DepotDownloader/staging").mkdirs()
        java.io.File(dir, ".DepotDownloader/depot.config")
            .writeBytes(ByteArray(19) { (it * 37 + 0x91).toByte() })
        java.io.File(dir, "video.mp4").writeBytes(ByteArray(4096) { it.toByte() })
        java.io.File(dir, ".we-browser.json").writeText("{}")
        try {
            val before = DownloadBookkeeping.check(dir)
            say("preflight check before: $before")
            assertTrue(before is DownloadBookkeeping.Check.Unusable)
            val line = DownloadBookkeeping.prepare(dir)
            say("preflight: $line")
            assertTrue(line != null && line.contains(DownloadBookkeeping.BACKUP_DIR))
            assertEquals(DownloadBookkeeping.Check.Clean, DownloadBookkeeping.check(dir))
            assertEquals(4096L, java.io.File(dir, "video.mp4").length())
            assertEquals(listOf("video.mp4"), WorkshopDownloader.contentFiles(dir).map { it.name })
        } finally {
            dir.parentFile?.deleteRecursively()
        }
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

    /**
     * Keyless Workshop search: PublishedFile.QueryFiles over the CM connection on an anonymous
     * logon, as the app's browse screen will use it. Logs the total and the first three titles,
     * then tries author names for those items (logged only; not asserted).
     */
    @Test
    fun anonymousQueryFiles() {
        SteamSession { say("steam: $it") }.use { s ->
            s.connect(timeoutSec = 60)
            val r = s.logOnAnonymous(timeoutSec = 60)
            assertTrue("anonymous logon failed: ${r.describe}", r.ok)
            val catalog = CmCatalog(s)
            val start = System.nanoTime()
            val page = runBlocking { catalog.query(WorkshopQuery(perPage = 10)) }
            val ms = (System.nanoTime() - start) / 1_000_000
            say("anonymous queryFiles: total ${page.total}, ${page.items.size} items, more ${page.hasMore}, $ms ms")
            page.items.take(3).forEachIndexed { i, item -> say("  ${i + 1}. ${item.title} | ${RecordLine.text(item)}") }
            val names = runCatching { runBlocking { catalog.personaNames(page.items.map { it.creatorId }) } }
            say("anonymous persona names: " + names.fold({ "${it.size} of ${page.items.map { i -> i.creatorId }.distinct().size}" }, { "failed: ${it.message}" }))
            assertTrue("no total", page.total > 0)
            assertTrue("no items", page.items.isNotEmpty())
        }
    }
}

