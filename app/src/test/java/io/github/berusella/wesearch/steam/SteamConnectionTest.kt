package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import weworkshop.steam.AuthBackend
import weworkshop.steam.AuthListener
import weworkshop.steam.AuthTokens
import weworkshop.steam.BegunAuth
import weworkshop.steam.CredentialsAuthFlow
import weworkshop.steam.GuardKind
import weworkshop.steam.LogOnOutcome
import weworkshop.steam.Page
import weworkshop.steam.WorkshopCatalog
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopItemInfo
import weworkshop.steam.WorkshopQuery
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.CompletableFuture

/** A connection whose behaviour each test scripts; nothing touches the network. */
class FakeHandle(val n: Int, private val script: FakeSteam) : SessionHandle {
    val disconnected = CompletableFuture<Boolean>()
    var loggedOn = false
    var closed = false
    var user: String? = null

    override fun connect(timeoutSec: Long) {
        script.connectResults.pollFirst()?.invoke()
    }

    override fun logOnAnonymous(timeoutSec: Long): LogOnOutcome {
        val r = script.anonResults.pollFirst() ?: EResult.OK
        loggedOn = r == EResult.OK
        return LogOnOutcome(r, null, if (loggedOn) "90000000000000001" else null)
    }

    override fun logOnWithToken(accountName: String, refreshToken: String, timeoutSec: Long): LogOnOutcome {
        script.tokenLogons += refreshToken
        script.onTokenLogon?.invoke()
        val r = script.tokenResults.pollFirst() ?: EResult.OK
        loggedOn = r == EResult.OK
        if (loggedOn) user = accountName
        return LogOnOutcome(r, null, null)
    }

    override fun awaitLicenses(timeoutSec: Long): List<License> {
        script.onLicenses?.invoke()
        return emptyList()
    }
    override val isLoggedOn: Boolean get() = loggedOn && !closed && !disconnected.isDone
    override fun whenDisconnected(): CompletableFuture<Boolean> = disconnected

    override val catalog: WorkshopCatalog = object : WorkshopCatalog {
        override suspend fun query(query: WorkshopQuery, cursor: String): Page {
            if (!isLoggedOn) throw IOException("request to query the Workshop was dropped (connection lost?)")
            script.queriesOn += n
            return Page(1, null, emptyList())
        }

        override suspend fun details(ids: List<Long>): List<WorkshopItem> = emptyList()
        override suspend fun personaNames(steamIds: List<Long>): Map<Long, String> = emptyMap()
    }

    override fun credentialsFlow(username: String, password: CharArray, deviceName: String, preferCode: Boolean, listener: AuthListener) =
        CredentialsAuthFlow(script.authBackend, listener, preferCode)

    override fun workshopItemInfo(appId: Int, pubFileId: Long): WorkshopItemInfo? = error("not used here")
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
    ): WorkshopDownloader.Result = error("not used here")

    override fun close() {
        closed = true
        disconnected.complete(true)
    }

    /** Steam or the network drops the connection. */
    fun drop() {
        disconnected.complete(false)
    }
}

class FakeSteam {
    val handles = mutableListOf<FakeHandle>()
    val connectResults = ArrayDeque<() -> Unit>()
    val anonResults = ArrayDeque<EResult>()
    val tokenResults = ArrayDeque<EResult>()
    val tokenLogons = mutableListOf<String>()
    var onTokenLogon: (() -> Unit)? = null
    var onLicenses: (() -> Unit)? = null
    val queriesOn = mutableListOf<Int>()
    var authTokens = AuthTokens("acc", "new-refresh", "access")

    val authBackend = object : AuthBackend {
        override fun begin() = BegunAuth(listOf(GuardKind.NONE), null, 0.001f)
        override fun poll(): AuthTokens? = authTokens
        override fun sendCode(code: String, kind: GuardKind) {}
        override fun reconnect() {}
    }

    /** Thrown by the next create() calls, then cleared (e.g. building the Steam configuration failed). */
    var createFailures = 0

    fun factory() = SessionFactory {
        if (createFailures > 0) {
            createFailures--
            throw IllegalStateException("could not build the configuration")
        }
        FakeHandle(handles.size + 1, this).also { handles += it }
    }
}

class MemoryLogins(var login: SavedLogin? = null) : LoginStore {
    var deletes = 0
    var broken = false
    /** Passing read failures still to come (a Keystore or I/O error that may pass). */
    var flakyReads = 0
    /** Runs inside save(), before the login is stored. */
    var beforeSave: (() -> Unit)? = null
    override fun exists() = login != null || broken
    override fun load(): SavedLogin? {
        if (broken) throw CorruptLoginException("bad tag")
        if (flakyReads > 0) {
            flakyReads--
            throw IOException("keystore busy")
        }
        return login
    }
    override fun save(login: SavedLogin) {
        beforeSave?.let { beforeSave = null; it() }
        this.login = login
        broken = false
    }
    override fun delete() {
        login = null
        broken = false
        deletes++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SteamConnectionTest {
    private val log = mutableListOf<String>()
    private val secrets = mutableMapOf<String, String>()

    /**
     * The connection's own scope on the test scheduler. Not backgroundScope: advanceUntilIdle()
     * skips background work, and the reconnect loop and the sign-in are exactly what is tested.
     */
    private fun TestScope.connection(steam: FakeSteam, logins: MemoryLogins = MemoryLogins()) = SteamConnection(
        scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
        factory = steam.factory(),
        tokens = logins,
        log = { log += it },
        addSecret = { v, label -> secrets[v] = label },
        clearSecrets = { secrets.clear() },
        clock = { testScheduler.currentTime },
        selfTests = false,
    )

    private suspend fun SteamConnection.query() = withSession(false) { it.catalog.query(WorkshopQuery(), "*") }

    @Test
    fun anonymousWithoutALoginAndOneSessionForParallelQueries() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.query()
        c.query()
        assertEquals(1, steam.handles.size)
        assertEquals(listOf(1, 1), steam.queriesOn)
        runCurrent()
        assertEquals(ConnState.Anonymous, c.state.value)
        assertEquals(SessionState.SignedOut(null), c.account.value)
    }

    @Test
    fun savedLoginLogsOnWithTheToken() = runTest {
        val steam = FakeSteam()
        val c = connection(steam, MemoryLogins(SavedLogin("acc", "refresh-1")))
        c.withSession(true) { }
        assertEquals(listOf("refresh-1"), steam.tokenLogons)
        runCurrent()
        assertEquals(ConnState.SignedIn(0), c.state.value)
        assertEquals(SessionState.SignedIn(0), c.account.value)
    }

    @Test
    fun downloadsNeedASignIn() = runTest {
        val c = connection(FakeSteam())
        try {
            c.withSession(true) { }
            fail("expected NotSignedInException")
        } catch (_: NotSignedInException) {
        }
    }

    @Test
    fun signInReplacesTheAnonymousSessionAndSignOutGoesBack() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        c.setUiActive(true)
        advanceUntilIdle()
        assertEquals(ConnState.Anonymous, c.state.value)
        val anon = steam.handles[0]

        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        // The sign-in ran on its own connection, which is now the live one.
        assertEquals(2, steam.handles.size)
        assertEquals(ConnState.SignedIn(0), c.state.value)
        assertEquals("new-refresh", logins.login?.refreshToken)
        assertTrue("the anonymous connection is closed", anon.closed)
        assertFalse(c.signingIn.value)
        c.query()
        assertEquals(2, steam.queriesOn.last())

        c.signOut()
        advanceUntilIdle()
        assertTrue(steam.handles[1].closed)
        assertEquals(null, logins.login)
        assertEquals(3, steam.handles.size)
        assertEquals(ConnState.Anonymous, c.state.value)
        assertEquals(SessionState.SignedOut("Signed out. The saved login was deleted."), c.account.value)
    }

    @Test
    fun aQueryInFlightFinishesOnTheOldSessionBeforeItCloses() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.setUiActive(true)
        advanceUntilIdle()
        val anon = steam.handles[0]
        var closedDuringBlock = true
        c.withSession(false) { live ->
            assertSame(anon, live.handle)
            c.signIn("acc", "pw".toCharArray(), preferCode = false)
            advanceUntilIdle()
            closedDuringBlock = anon.closed
        }
        assertFalse(closedDuringBlock)
        advanceUntilIdle()
        assertTrue(anon.closed)
    }

    @Test
    fun dropWhileWantedReconnectsAtOnce() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.setUiActive(true)
        advanceUntilIdle()
        advanceTimeBy(SteamConnection.QUICK_DROP_MS + 1_000)
        steam.handles[0].drop()
        runCurrent()
        assertEquals(2, steam.handles.size)
        assertEquals(ConnState.Anonymous, c.state.value)
        assertTrue(log.any { it.startsWith("The Steam connection was lost") })
    }

    @Test
    fun quickDropsAfterALogonReconnectWithBackoff() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.setUiActive(true)
        runCurrent()
        assertEquals(1, steam.handles.size)
        // Dropped right after the logon: wait 1 s, then 3 s, instead of reconnecting at once.
        steam.handles[0].drop()
        runCurrent()
        assertEquals(1, steam.handles.size)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(2, steam.handles.size)
        steam.handles[1].drop()
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, steam.handles.size)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(3, steam.handles.size)
        // A session that lived a while drops: at once again, and the count starts over.
        advanceTimeBy(SteamConnection.QUICK_DROP_MS + 1_000)
        steam.handles[2].drop()
        runCurrent()
        assertEquals(4, steam.handles.size)
        assertEquals(ConnState.Anonymous, c.state.value)
    }

    @Test
    fun dropInTheBackgroundReconnectsLazilyBeforeTheNextQuery() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.setUiActive(true)
        advanceUntilIdle()
        c.setUiActive(false)
        steam.handles[0].drop()
        advanceUntilIdle()
        assertEquals(1, steam.handles.size)
        assertEquals(ConnState.Disconnected, c.state.value)
        c.query()
        assertEquals(2, steam.handles.size)
        assertEquals(listOf(2), steam.queriesOn)
    }

    @Test
    fun connectTimeoutTriesAnotherServer() = runTest {
        val steam = FakeSteam()
        steam.connectResults += { throw IOException("timed out after 15s waiting to connect to Steam") }
        val c = connection(steam)
        c.query()
        assertEquals(2, steam.handles.size)
        assertTrue(steam.handles[0].closed)
        runCurrent()
        assertEquals(ConnState.Anonymous, c.state.value)
        assertTrue(log.any { it.contains("Connect attempt 1 failed: no answer in time") })
    }

    @Test
    fun allServersFailingGoesOfflineAndRetriesWithBackoffWhileWanted() = runTest {
        val steam = FakeSteam()
        repeat(3) { steam.connectResults += { throw IOException("timed out") } }
        val c = connection(steam)
        c.setUiActive(true)
        runCurrent()
        val st = c.state.value
        assertTrue("offline: $st", st is ConnState.Offline)
        assertEquals(3, steam.handles.size)
        // First retry after 1 s; it succeeds.
        advanceTimeBy(500)
        assertEquals(3, steam.handles.size)
        advanceTimeBy(600)
        runCurrent()
        assertEquals(4, steam.handles.size)
        assertEquals(ConnState.Anonymous, c.state.value)
    }

    @Test
    fun offlineQueryThrowsAndNoRetriesInTheBackground() = runTest {
        val steam = FakeSteam()
        repeat(3) { steam.connectResults += { throw IOException("timed out") } }
        val c = connection(steam)
        try {
            c.query()
            fail("expected SteamOfflineException")
        } catch (_: SteamOfflineException) {
        }
        advanceTimeBy(120_000)
        assertEquals(3, steam.handles.size)
    }

    @Test
    fun networkBackSkipsTheBackoff() = runTest {
        val steam = FakeSteam()
        repeat(6) { steam.connectResults += { throw IOException("timed out") } }
        val c = connection(steam)
        c.setUiActive(true)
        runCurrent()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(6, steam.handles.size) // second round failed too; next try in 3 s
        c.onNetworkAvailable()
        runCurrent()
        assertEquals(7, steam.handles.size)
        assertEquals(ConnState.Anonymous, c.state.value)
    }

    @Test
    fun rejectedTokenIsDeletedAndBrowsingContinuesAnonymously() = runTest {
        val steam = FakeSteam()
        steam.tokenResults += EResult.AccessDenied
        val logins = MemoryLogins(SavedLogin("acc", "old"))
        val c = connection(steam, logins)
        c.query()
        assertEquals(null, logins.login)
        assertEquals(1, logins.deletes)
        runCurrent()
        val st = c.state.value
        assertTrue("needs login: $st", st is ConnState.NeedsLogin)
        assertEquals(2, steam.handles.size)
        assertEquals(listOf(2), steam.queriesOn)
        assertTrue(c.account.value is SessionState.SignedOut)
        // A download then says so instead of trying.
        try {
            c.withSession(true) { }
            fail("expected NotSignedInException")
        } catch (_: NotSignedInException) {
        }
    }

    @Test
    fun rejectedTokenWhenADownloadAsksThrowsNotSignedIn() = runTest {
        val steam = FakeSteam()
        steam.tokenResults += EResult.InvalidPassword
        val c = connection(steam, MemoryLogins(SavedLogin("acc", "old")))
        try {
            c.withSession(true) { }
            fail("expected NotSignedInException")
        } catch (e: NotSignedInException) {
            assertTrue(e.message!!.contains("rejected"))
        }
    }

    @Test
    fun transientTokenFailureKeepsTheLogin() = runTest {
        val steam = FakeSteam()
        repeat(3) { steam.tokenResults += EResult.ServiceUnavailable }
        val logins = MemoryLogins(SavedLogin("acc", "keep"))
        val c = connection(steam, logins)
        try {
            c.query()
            fail("expected SteamOfflineException")
        } catch (_: SteamOfflineException) {
        }
        assertEquals("keep", logins.login?.refreshToken)
        runCurrent()
        val st = c.state.value
        assertTrue("offline with login: $st", st is ConnState.Offline && st.hasLogin)
        assertTrue(c.account.value is SessionState.Offline)
    }

    @Test
    fun everyDefiniteRejectionDeletesTheLogin() = runTest {
        for (code in listOf(EResult.Revoked, EResult.Expired, EResult.InvalidSignature, EResult.AccountLogonDenied)) {
            val steam = FakeSteam()
            steam.tokenResults += code
            val logins = MemoryLogins(SavedLogin("acc", "old"))
            val c = connection(steam, logins)
            c.query()
            assertEquals("$code", null, logins.login)
        }
    }

    @Test
    fun anUnknownResultKeepsTheLogin() = runTest {
        val steam = FakeSteam()
        repeat(3) { steam.tokenResults += EResult.Fail }
        val logins = MemoryLogins(SavedLogin("acc", "keep"))
        val c = connection(steam, logins)
        try {
            c.query()
            fail("expected SteamOfflineException")
        } catch (_: SteamOfflineException) {
        }
        assertEquals("keep", logins.login?.refreshToken)
        assertEquals(0, logins.deletes)
        runCurrent()
        val st = c.state.value
        assertTrue("offline with login: $st", st is ConnState.Offline && st.hasLogin)
        // The next logon works: the count starts again.
        c.withSession(true) { }
        runCurrent()
        assertEquals(ConnState.SignedIn(0), c.state.value)
    }

    @Test
    fun repeatedUnknownResultsEndInNeedsLoginInsteadOfLoopingForEver() = runTest {
        val steam = FakeSteam()
        repeat(20) { steam.tokenResults += EResult.Fail }
        val logins = MemoryLogins(SavedLogin("acc", "keep"))
        val c = connection(steam, logins)
        c.setUiActive(true) // the reconnect loop keeps trying while the app is open
        advanceTimeBy(10 * 60_000)
        runCurrent()
        assertEquals(LogonResults.UNKNOWN_LIMIT, steam.tokenLogons.size)
        val st = c.state.value
        assertTrue("needs login: $st", st is ConnState.NeedsLogin)
        assertTrue(c.account.value is SessionState.SignedOut)
        // Kept on disk, browsing works anonymously, a download is told to sign in.
        assertEquals("keep", logins.login?.refreshToken)
        assertEquals(0, logins.deletes)
        c.query()
        try {
            c.withSession(true) { }
            fail("expected NotSignedInException")
        } catch (_: NotSignedInException) {
        }
        advanceTimeBy(10 * 60_000)
        assertEquals("no more logons with it", LogonResults.UNKNOWN_LIMIT, steam.tokenLogons.size)

        // Retry on the account screen tries it again.
        steam.tokenResults.clear()
        c.retrySavedLogin()
        advanceUntilIdle()
        assertEquals(ConnState.SignedIn(0), c.state.value)
    }

    @Test
    fun aThrottleIsWaitedOutAndNeverCounted() = runTest {
        val steam = FakeSteam()
        repeat(9) { steam.tokenResults += EResult.AccountLoginDeniedThrottle }
        val logins = MemoryLogins(SavedLogin("acc", "keep"))
        val c = connection(steam, logins)
        repeat(3) {
            try {
                c.query()
                fail("expected SteamOfflineException")
            } catch (_: SteamOfflineException) {
            }
        }
        runCurrent()
        assertEquals(9, steam.tokenLogons.size)
        assertTrue(c.state.value is ConnState.Offline)
        assertEquals("keep", logins.login?.refreshToken)
    }

    @Test
    fun aPassingReadErrorKeepsTheLogin() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins(SavedLogin("acc", "keep")).apply { flakyReads = 1 }
        val c = connection(steam, logins)
        c.query() // browsing goes on anonymously
        assertEquals(0, logins.deletes)
        try {
            c.withSession(true) { }
        } catch (e: Exception) {
            fail("the read works again: $e")
        }
        assertEquals(listOf("keep"), steam.tokenLogons)
    }

    @Test
    fun aPassingReadErrorMakesADownloadWait() = runTest {
        val logins = MemoryLogins(SavedLogin("acc", "keep")).apply { flakyReads = 1 }
        val c = connection(FakeSteam(), logins)
        try {
            c.withSession(true) { }
            fail("expected SteamOfflineException")
        } catch (_: SteamOfflineException) {
        }
        assertEquals("keep", logins.login?.refreshToken)
    }

    @Test
    fun unreadableLoginIsDeletedAndBrowsingStaysAnonymous() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins().apply { broken = true }
        val c = connection(steam, logins)
        c.query()
        assertEquals(1, logins.deletes)
        runCurrent()
        assertTrue(c.state.value is ConnState.NeedsLogin)
        assertTrue(steam.tokenLogons.isEmpty())
    }

    @Test
    fun signInClearsNeedsLogin() = runTest {
        val steam = FakeSteam()
        steam.tokenResults += EResult.AccessDenied
        val c = connection(steam, MemoryLogins(SavedLogin("acc", "old")))
        c.query()
        runCurrent()
        assertTrue(c.state.value is ConnState.NeedsLogin)
        c.signIn("acc", "pw".toCharArray(), false)
        advanceUntilIdle()
        assertEquals(ConnState.SignedIn(0), c.state.value)
    }

    @Test
    fun failedSignInKeepsTheOldSessionAndShowsWhy() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.query()
        steam.connectResults += { throw IOException("refused") }
        c.signIn("acc", "pw".toCharArray(), false)
        advanceUntilIdle()
        assertEquals(ConnState.Anonymous, c.state.value)
        assertFalse(steam.handles[0].closed)
        assertTrue(steam.handles[1].closed)
        assertEquals(SessionState.SignedOut("Could not connect to Steam. Check the internet connection and try again."), c.account.value)
        assertFalse(c.signingIn.value)
    }

    @Test
    fun signOutForgetsTheRegisteredSecrets() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals("account", secrets["acc"])
        assertEquals("token", secrets["new-refresh"])
        c.signOut()
        advanceUntilIdle()
        assertTrue(secrets.isEmpty())
    }

    /** 2A-L2: cancelled before the coroutine body ran, the attempt is still ended: flags, step, password. */
    @Test
    fun aSignInCancelledBeforeItsBodyRanIsEndedCleanly() = runTest {
        val steam = FakeSteam()
        val c = connection(steam)
        val pw = "pw".toCharArray()
        c.signIn("acc", pw, preferCode = false)
        assertTrue(c.signingIn.value)
        c.cancelSignIn() // the scheduler has not run anything yet
        runCurrent()
        assertFalse(c.signingIn.value)
        assertTrue(pw.all { it == '\u0000' })
        assertTrue(steam.handles.isEmpty()) // the body never ran
        assertEquals(SessionState.SignedOut("Sign-in cancelled."), c.account.value)
        // The next attempt is not blocked.
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals(ConnState.SignedIn(0), c.state.value)
    }

    @Test
    fun aSessionThatCanNotBeCreatedEndsTheSignInCleanly() = runTest {
        val steam = FakeSteam()
        steam.createFailures = 1
        val c = connection(steam)
        val pw = "pw".toCharArray()
        c.signIn("acc", pw, preferCode = false)
        advanceUntilIdle()
        assertFalse(c.signingIn.value)
        assertTrue(pw.all { it == '\u0000' })
        assertEquals(SessionState.SignedOut("Could not connect to Steam. Check the internet connection and try again."), c.account.value)
        // The next attempt works.
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals(ConnState.SignedIn(0), c.state.value)
    }

    @Test
    fun cancelAfterSteamAcceptedDeletesTheJustSavedLogin() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        c.query()
        // The user taps Cancel while the screen says "Signing in" (token already saved).
        steam.onTokenLogon = { c.cancelSignIn() }
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals(null, logins.login)
        assertFalse(c.hasLogin.value)
        assertFalse(c.signingIn.value)
        assertEquals(ConnState.Anonymous, c.state.value)
        assertEquals(SessionState.SignedOut("Sign-in cancelled."), c.account.value)
    }

    @Test
    fun cancelWhileWaitingForLicensesDeletesTheLoginToo() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        steam.onLicenses = { c.cancelSignIn() }
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals(null, logins.login)
        assertFalse(c.hasLogin.value)
        assertTrue(steam.handles.last().closed)
    }

    @Test
    fun signOutBeforeTheTokenIsWrittenStillLeavesNoLogin() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        c.query()
        // Sign out runs after Steam accepted the sign-in but before save() writes the file.
        logins.beforeSave = { c.signOut() }
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals(null, logins.login)
        assertFalse(c.hasLogin.value)
        assertTrue(c.state.value !is ConnState.SignedIn)
    }

    @Test
    fun signOutWhileTheNewSessionWaitsForLicensesDoesNotInstallIt() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        c.query()
        steam.onLicenses = { c.signOut() }
        c.signIn("acc", "pw".toCharArray(), preferCode = false)
        advanceUntilIdle()
        assertEquals(null, logins.login)
        assertTrue(c.state.value !is ConnState.SignedIn)
        assertTrue(steam.handles[1].closed)
    }

    @Test
    fun aCancelledConnectDoesNotLeaveTheLinkOnConnecting() = runTest {
        val steam = FakeSteam()
        val c = connection(steam, MemoryLogins(SavedLogin("acc", "t")))
        lateinit var job: kotlinx.coroutines.Job
        steam.connectResults += { job.cancel() }
        job = launch { c.query() }
        advanceUntilIdle()
        assertTrue(job.isCancelled)
        assertEquals(LinkState.Down, c.link.value)
        assertEquals(ConnState.Disconnected, c.state.value)
    }

    @Test
    fun aRejectedTokenNextToAWorkingAnonymousSessionKeepsTheLinkUp() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        c.query()
        logins.login = SavedLogin("acc", "old") // e.g. "The login was saved, but logging on failed"
        steam.tokenResults += EResult.AccessDenied
        try {
            c.withSession(true) { }
            fail("expected NotSignedInException")
        } catch (_: NotSignedInException) {
        }
        assertEquals(LinkState.Up(false, 0), c.link.value)
        c.query()
        assertEquals(1, steam.handles.count { !it.closed })
    }

    @Test
    fun aFailedTokenLogonNextToAnAnonymousSessionIsRetriedByTheReconnectLoop() = runTest {
        val steam = FakeSteam()
        val logins = MemoryLogins()
        val c = connection(steam, logins)
        c.query()
        logins.login = SavedLogin("acc", "t")
        repeat(3) { steam.tokenResults += EResult.ServiceUnavailable }
        try {
            c.withSession(true) { }
            fail("expected SteamOfflineException")
        } catch (_: SteamOfflineException) {
        }
        runCurrent()
        assertTrue(c.state.value is ConnState.Offline)
        // The app comes to the front: the token logon is tried again although browsing works.
        c.setUiActive(true)
        advanceUntilIdle()
        assertEquals(ConnState.SignedIn(0), c.state.value)
    }

    @Test
    fun combinedStatesArePure() {
        assertEquals(ConnState.Disconnected, ConnStates.of(LinkState.Down, null, null, false))
        assertEquals(ConnState.NeedsLogin("x"), ConnStates.of(LinkState.Up(false, 0), null, "x", false))
        assertEquals(ConnState.SignedIn(3), ConnStates.of(LinkState.Up(true, 3), null, "x", true))
        val step = SessionState.AwaitingCode(CodeKind.DEVICE, null, false)
        assertEquals(ConnState.SigningIn(step), ConnStates.of(LinkState.Up(false, 0), step, null, false))
        assertEquals(step, ConnStates.account(ConnState.SigningIn(step), false, null))
        assertEquals(
            SessionState.Working("Connecting to Steam", interactive = false),
            ConnStates.account(ConnState.Connecting(1, withLogin = true), true, null),
        )
        assertNotSame(ConnState.Anonymous, ConnStates.of(LinkState.Connecting(1, false), null, null, false))
    }
}
