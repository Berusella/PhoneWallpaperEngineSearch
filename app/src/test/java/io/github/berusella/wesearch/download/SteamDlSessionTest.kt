package io.github.berusella.wesearch.download

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.steam.SessionHandle
import io.github.berusella.wesearch.steam.SteamConnection
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.AuthListener
import weworkshop.steam.CredentialsAuthFlow
import weworkshop.steam.LogOnOutcome
import weworkshop.steam.WorkshopCatalog
import weworkshop.steam.WorkshopItemInfo
import java.io.File
import java.util.concurrent.CompletableFuture
import weworkshop.steam.WorkshopDownloader.Result as DownloadResult

/** A handle that only answers item details and downloads, as scripted. */
private class ScriptedHandle : SessionHandle {
    var info: WorkshopItemInfo? = null
    var lines: List<String> = emptyList()
    var result: DownloadResult = DownloadResult.Done(1, 1)
    var loggedOn = true
    var asked: Triple<Int, Long, Long>? = null

    override fun workshopItemInfo(appId: Int, pubFileId: Long) = info

    override fun downloadWorkshopItem(
        appId: Int,
        pubFileId: Long,
        outputDir: File,
        licenses: List<License>,
        stallTimeoutSec: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
        out: (String) -> Unit,
        onError: (String, Throwable) -> Unit,
    ): DownloadResult {
        asked = Triple(appId, pubFileId, stallTimeoutSec)
        lines.forEach(out)
        return result
    }

    override val isLoggedOn: Boolean get() = loggedOn
    override fun connect(timeoutSec: Long) { error("not used") }
    override fun logOnAnonymous(timeoutSec: Long): LogOnOutcome = error("not used")
    override fun logOnWithToken(accountName: String, refreshToken: String, timeoutSec: Long): LogOnOutcome = error("not used")
    override fun awaitLicenses(timeoutSec: Long): List<License> = error("not used")
    override fun whenDisconnected(): CompletableFuture<Boolean> = error("not used")
    override val catalog: WorkshopCatalog get() = error("not used")
    override fun credentialsFlow(username: String, password: CharArray, deviceName: String, preferCode: Boolean, listener: AuthListener): CredentialsAuthFlow =
        error("not used")
    override fun close() {}
}

class SteamDlSessionTest {
    private fun info(result: EResult, title: String = "A title", app: Int = WorkshopPaths.WALLPAPER_ENGINE_APP_ID, size: Long = 5_000) =
        WorkshopItemInfo(result, title, app, fileType = 0, fileSize = size, manifestId = 1, timeUpdated = 0, banned = false)

    @Test
    fun itemDetailsMapToStatus() = runTest {
        val h = ScriptedHandle()
        val s = SteamDlSession(h, emptyList())
        assertNull(s.itemInfo(1))
        val cases = mapOf(
            EResult.OK to ItemInfo.Status.OK,
            EResult.FileNotFound to ItemInfo.Status.NOT_FOUND,
            EResult.Invalid to ItemInfo.Status.NOT_FOUND,
            EResult.AccessDenied to ItemInfo.Status.NO_ACCESS,
            EResult.Banned to ItemInfo.Status.NO_ACCESS,
            EResult.Fail to ItemInfo.Status.OTHER,
        )
        for ((r, status) in cases) {
            h.info = info(r)
            assertEquals(r.toString(), status, s.itemInfo(1)?.status)
        }
        h.info = info(EResult.OK, title = " ", size = 0)
        val i = s.itemInfo(1)!!
        assertNull(i.title)
        assertNull(i.fileSize)
        assertEquals("OK", i.detail)
        assertEquals(SteamConnection.LOGIN_ID, s.loginId)
    }

    @Test
    fun downloadPassesTheResultThroughAndRedactsTheJobLog() = runTest {
        val h = ScriptedHandle()
        val s = SteamDlSession(h, emptyList())
        val fakeJwt = "eyJ0eXAiOiJKV1Qi.eyJzdWIiOiIxMjM0.c2lnbmF0dXJlX3g"
        h.lines = listOf("download started", "status: token $fakeJwt")
        h.result = DownloadResult.Stalled(120, "Timeout")
        val jobLog = mutableListOf<String>()
        AppLog.clear()
        val r = s.download(7, File("unused"), 90, { false }, {}, { jobLog += it })
        assertSame(h.result, r)
        assertEquals(Triple(WorkshopPaths.WALLPAPER_ENGINE_APP_ID, 7L, 90L), h.asked)
        assertEquals(listOf("download started", "status: token <token>"), jobLog)
        val app = AppLog.text()
        assertFalse(app, app.contains(fakeJwt))
        assertTrue(app, app.contains("dl 7: RESULT FAILED no progress for 120s (last error: Timeout)"))

        h.result = DownloadResult.Done(3, 3_000)
        s.download(8, File("unused"), 90, { false }, {}, {})
        assertTrue(AppLog.text().contains("dl 8: RESULT OK 3000 bytes, 3 files"))
    }

    @Test
    fun aliveFollowsTheHandle() {
        val h = ScriptedHandle()
        val s = SteamDlSession(h, emptyList())
        assertTrue(s.alive)
        h.loggedOn = false
        assertFalse(s.alive)
    }
}
