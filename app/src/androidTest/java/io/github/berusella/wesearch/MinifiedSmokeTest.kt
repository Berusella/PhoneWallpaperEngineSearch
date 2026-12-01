package io.github.berusella.wesearch

import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.data.SettingsStore
import io.github.berusella.wesearch.logic.QueueFile
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.steam.CachedResults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import weworkshop.steam.AuthFailure
import weworkshop.steam.AuthListener
import weworkshop.steam.AuthMessages
import weworkshop.steam.GuardKind
import weworkshop.steam.SteamSession
import weworkshop.steam.WorkshopDownloader
import java.io.File

/**
 * Code paths R8 could break that the other tests don't reach, run against the minified qa
 * build, without an account:
 *  - the Authentication service (begin a QR auth session nobody scans, poll it for 20 s), the
 *    same protobuf messages and unified-service plumbing the password sign-in uses;
 *  - DepotDownloader on an anonymous logon: it must end with a plain failure reason (no
 *    licence), not a missing class, method or field (the SupportedWorkshopFileTypes reflection
 *    runs before any licence check);
 *  - kotlinx.serialization of the app's files (settings, jobs, results cache).
 */
@RunWith(AndroidJUnit4::class)
class MinifiedSmokeTest {
    private fun say(msg: String) = Log.i("WeSmoke", msg)

    private val r8Problems = Regex("NoSuchMethod|NoSuchField|ClassNotFound|NoClassDefFound|ClassCast|AbstractMethod|IncompatibleClassChange|ExceptionInInitializer")

    @Test
    fun qrAuthSessionBeginsAndPolls() {
        SteamSession { say("steam: $it") }.use { s ->
            s.connect(timeoutSec = 60)
            var started = false
            val flow = s.qrProbeFlow(20, object : AuthListener {
                override fun waitingForApproval(how: GuardKind, codeAlternative: GuardKind?) {
                    started = true
                }
                override fun codeNeeded(kind: GuardKind, emailHint: String?, previousRejected: Boolean) {}
                override fun checkingCode() {}
                override fun reconnecting() {}
                override fun log(line: String) {
                    say("auth: $line")
                }
            })
            val outcome = try {
                flow.run()
                "confirmed (unexpected)"
            } catch (e: AuthFailure) {
                e.message.orEmpty()
            }
            say("minified: QR auth session started $started, ended with \"$outcome\"")
            assertTrue("the QR session never started", started)
            assertEquals(AuthMessages.WAITED_TOO_LONG, outcome)
        }
    }

    @Test
    fun depotDownloaderFailsCleanlyWithoutALicence() {
        val ctx = ApplicationProvider.getApplicationContext<WeApp>()
        val dir = File(ctx.cacheDir, "minified-dl/2717470446").apply { deleteRecursively(); mkdirs() }
        val errors = mutableListOf<String>()
        try {
            SteamSession { say("steam: $it") }.use { s ->
                s.connect(timeoutSec = 60)
                val r = s.logOnAnonymous(timeoutSec = 60)
                assertTrue("anonymous logon failed: ${r.describe}", r.ok)
                val info = runCatching { s.getWorkshopItemInfo(431960, 2717470446L) }
                say("minified: item details " + info.fold({ "${it?.result} type ${it?.fileType} size ${it?.fileSize}" }, { "failed: ${it.javaClass.name}: ${it.message}" }))
                info.exceptionOrNull()?.let { assertFalse("R8: ${it.javaClass.name}", r8Problems.containsMatchIn(it.javaClass.name)) }
                val res = WorkshopDownloader(s, out = { say("dl: $it") }, onError = { m, e ->
                    errors += "$m: ${e.javaClass.name}: ${e.message}"
                    say("dl error: $m: ${e.javaClass.name}: ${e.message}")
                }).download(431960, 2717470446L, dir, licenses = emptyList(), stallTimeoutSec = 60)
                val detail = (res as? WorkshopDownloader.Result.Failure)?.detail
                say("minified: anonymous download -> ${res.javaClass.simpleName}, detail \"$detail\"")
                val all = (errors + listOfNotNull(detail)).joinToString(" | ")
                assertFalse("R8 removed something the downloader needs: $all", r8Problems.containsMatchIn(all))
            }
        } finally {
            dir.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun appFilesSerialize() {
        val ctx = ApplicationProvider.getApplicationContext<WeApp>()
        val d = File(ctx.cacheDir, "minified-json").apply { deleteRecursively(); mkdirs() }
        try {
            val s = AppSettings(layout = "list", favoritesLayout = "g2", imageCacheMb = 500, animatePreviews = true, downloadDir = "/storage/emulated/0/Download/X")
            SettingsStore(File(d, "settings.json")).save(s)
            assertEquals(s, SettingsStore(File(d, "settings.json")).load())
            val jobs = JsonStore(File(d, "jobs.json"), QueueFile.serializer())
            val q = QueueFile(paused = true, jobs = listOf(Job(id = 1, title = "t", state = JobState.NEEDS_LOGIN, attempts = 2)))
            jobs.write(q)
            assertEquals(q, jobs.read())
            val cache = JsonStore(File(d, "results.json"), CachedResults.serializer())
            cache.write(CachedResults(key = "k", savedAt = 1, total = 3, cursor = "*", hasMore = true, firstVisible = 0, items = emptyList(), firstPage = null))
            assertEquals("k", cache.read()?.key)
            say("minified: settings, jobs and results cache round trip OK")
        } finally {
            d.deleteRecursively()
        }
    }
}
