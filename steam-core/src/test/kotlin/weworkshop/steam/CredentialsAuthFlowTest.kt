package weworkshop.steam

import `in`.dragonbra.javasteam.enums.EResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.ArrayDeque

/** The sign-in state machine against a scripted fake of Steam (no network). */
class CredentialsAuthFlowTest {
    private val tokens = AuthTokens("acc", "refresh", "access")

    /** Each poll/sendCode/reconnect takes the next scripted step; an empty poll script means "not yet". */
    private class FakeBackend(
        var guards: List<GuardKind> = listOf(GuardKind.APPROVE_IN_APP, GuardKind.APP_CODE),
        val polls: ArrayDeque<() -> AuthTokens?> = ArrayDeque(),
        val sends: ArrayDeque<(String) -> Unit> = ArrayDeque(),
        val reconnects: ArrayDeque<() -> Unit> = ArrayDeque(),
    ) : AuthBackend {
        var begins = 0
        var pollCount = 0
        val sentCodes = mutableListOf<String>()
        var reconnectCount = 0
        var connected = true

        override fun begin(): BegunAuth {
            if (!connected) throw ConnectionLostException("not connected")
            begins++
            return BegunAuth(guards, null, 0.001f)
        }

        override fun poll(): AuthTokens? {
            if (!connected) throw ConnectionLostException("not connected")
            pollCount++
            return polls.pollFirst()?.invoke()
        }

        override fun sendCode(code: String, kind: GuardKind) {
            if (!connected) throw ConnectionLostException("not connected")
            sentCodes += code
            sends.pollFirst()?.invoke(code)
        }

        override fun reconnect() {
            reconnectCount++
            reconnects.pollFirst()?.invoke()
            connected = true
        }

        /** Drops the connection the way JavaSteam's watchdog or Steam's CM does. */
        fun dropConnection(): Nothing {
            connected = false
            throw ConnectionLostException("disconnected")
        }
    }

    private class Recorder : AuthListener {
        val events = mutableListOf<String>()
        var onCode: (GuardKind, Boolean) -> Unit = { _, _ -> }
        override fun waitingForApproval(how: GuardKind, codeAlternative: GuardKind?) { events += "approve:$how:$codeAlternative" }
        override fun codeNeeded(kind: GuardKind, emailHint: String?, previousRejected: Boolean) {
            events += "code:$kind:$previousRejected"
            onCode(kind, previousRejected)
        }
        override fun checkingCode() { events += "checking" }
        override fun reconnecting() { events += "reconnecting" }
        override fun log(line: String) {}
    }

    private fun flow(b: AuthBackend, l: AuthListener, preferCode: Boolean = false, maxReconnects: Int = 5) =
        CredentialsAuthFlow(
            backend = b, listener = l, preferCode = preferCode,
            maxWaitMillis = 10_000, minPollMillis = 1, maxReconnects = maxReconnects,
            reconnectDelaysMillis = listOf(1L),
        )

    @Test
    fun approvalWaitSurvivesRepeatedDisconnectsOnTheSameSession() {
        val b = FakeBackend()
        // Several minutes of waiting compressed: polls, drops, polls, drops, then the user approves.
        repeat(3) { b.polls.add { null } }
        b.polls.add { b.dropConnection() }
        repeat(3) { b.polls.add { null } }
        b.polls.add { b.dropConnection() }
        b.polls.add { null }
        b.polls.add { tokens }
        val l = Recorder()
        assertEquals(tokens, flow(b, l).run())
        assertEquals("one auth session, continued after each reconnect", 1, b.begins)
        assertEquals(2, b.reconnectCount)
        assertEquals("approve:APPROVE_IN_APP:APP_CODE", l.events.first())
    }

    @Test
    fun pollingAlsoRunsWhileWaitingForACode() {
        val b = FakeBackend()
        repeat(5) { b.polls.add { null } }
        b.polls.add { tokens } // e.g. approved in the Steam app although a code was asked for
        val l = Recorder()
        assertEquals(tokens, flow(b, l, preferCode = true).run())
        assertEquals("code:APP_CODE:false", l.events.first())
        assertEquals(6, b.pollCount)
    }

    @Test
    fun codeSentIntoADroppedConnectionIsResentAfterReconnecting() {
        val b = FakeBackend()
        b.polls.add { null }
        b.sends.add { b.dropConnection() } // the user's run: the code went to a dead connection
        b.polls.add { tokens }
        val l = Recorder()
        lateinit var f: CredentialsAuthFlow
        l.onCode = { _, _ -> f.submitCode("ABCDE") }
        f = flow(b, l, preferCode = true)
        assertEquals(tokens, f.run())
        assertEquals(listOf("ABCDE", "ABCDE"), b.sentCodes)
        assertEquals(1, b.begins)
        assertEquals(1, b.reconnectCount)
    }

    @Test
    fun wrongCodeIsAskedForAgainInTheSameSession() {
        val b = FakeBackend()
        b.sends.add { throw AuthStepException(EResult.TwoFactorCodeMismatch, "x") }
        b.polls.add { null }
        b.polls.add { tokens }
        val l = Recorder()
        lateinit var f: CredentialsAuthFlow
        var n = 0
        l.onCode = { _, _ -> f.submitCode("CODE${++n}") }
        f = flow(b, l, preferCode = true)
        assertEquals(tokens, f.run())
        assertEquals(listOf("CODE1", "CODE2"), b.sentCodes)
        assertTrue(l.events.contains("code:APP_CODE:true"))
        assertEquals(1, b.begins)
    }

    @Test
    fun tooManyWrongCodesEndTheAttempt() {
        val b = FakeBackend()
        repeat(10) { b.sends.add { throw AuthStepException(EResult.TwoFactorCodeMismatch, "x") } }
        val l = Recorder()
        lateinit var f: CredentialsAuthFlow
        l.onCode = { _, _ -> f.submitCode("00000") }
        f = flow(b, l, preferCode = true)
        val e = expectFailure { f.run() }
        assertEquals(AuthMessages.TOO_MANY_CODES, e.message)
    }

    @Test
    fun sessionGoneAfterReconnectStartsANewSessionOnce() {
        val b = FakeBackend()
        b.polls.add { b.dropConnection() }
        b.polls.add { throw AuthStepException(EResult.FileNotFound, "x") }
        b.polls.add { tokens }
        val l = Recorder()
        assertEquals(tokens, flow(b, l).run())
        assertEquals(2, b.begins)
        assertEquals(2, l.events.count { it.startsWith("approve:") })
    }

    @Test
    fun sessionGoneWhileConnectedIsAPlainFailure() {
        val b = FakeBackend()
        b.polls.add { null }
        b.polls.add { throw AuthStepException(EResult.FileNotFound, "x") }
        val e = expectFailure { flow(b, Recorder()).run() }
        assertEquals(AuthMessages.describe(EResult.FileNotFound), e.message)
        assertEquals(EResult.FileNotFound, e.result)
        assertEquals("no automatic restart: it may have been declined in the Steam app", 1, b.begins)
    }

    @Test
    fun connectionThatCannotBeRestoredEndsWithTheConnectionLostMessage() {
        val b = FakeBackend()
        repeat(20) { b.polls.add { b.dropConnection() } }
        repeat(20) { b.reconnects.add { throw java.io.IOException("no network") } }
        // reconnect() in the fake marks the connection up only if the script step doesn't throw
        val e = expectFailure { flow(b, Recorder(), maxReconnects = 3).run() }
        assertEquals(AuthMessages.CONNECTION_LOST, e.message)
        assertEquals(3, b.reconnectCount)
    }

    @Test
    fun transientAnswersAreRetried() {
        val b = FakeBackend()
        b.polls.add { throw AuthStepException(EResult.ServiceUnavailable, "x") }
        b.polls.add { throw AuthStepException(EResult.Busy, "x") }
        b.polls.add { tokens }
        assertEquals(tokens, flow(b, Recorder()).run())
    }

    @Test
    fun noGuardFinishesOnTheFirstPoll() {
        val b = FakeBackend(guards = listOf(GuardKind.NONE))
        b.polls.add { tokens }
        val l = Recorder()
        assertEquals(tokens, flow(b, l).run())
        assertTrue(l.events.isEmpty())
    }

    @Test
    fun emailCodeIsAskedForWhenThatIsAllSteamOffers() {
        val b = FakeBackend(guards = listOf(GuardKind.EMAIL_CODE))
        b.polls.add { null }
        b.polls.add { tokens }
        val l = Recorder()
        lateinit var f: CredentialsAuthFlow
        l.onCode = { _, _ -> f.submitCode("X1Y2Z") }
        f = flow(b, l)
        assertEquals(tokens, f.run())
        assertEquals("code:EMAIL_CODE:false", l.events.first())
    }

    @Test
    fun codeIsRefusedWhenOnlyApprovalIsPossible() {
        val b = FakeBackend(guards = listOf(GuardKind.APPROVE_IN_APP))
        val f = flow(b, Recorder())
        val t = Thread { runCatching { f.run() } }
        t.start()
        Thread.sleep(100)
        assertEquals(false, f.submitCode("12345"))
        f.cancel()
        t.join(2000)
        assertEquals(false, t.isAlive)
    }

    @Test
    fun cancelStopsAWaitingFlow() {
        val b = FakeBackend()
        val f = flow(b, Recorder())
        var thrown: Throwable? = null
        val t = Thread { thrown = runCatching { f.run() }.exceptionOrNull() }
        t.start()
        Thread.sleep(100)
        f.cancel()
        t.join(2000)
        assertTrue(thrown is InterruptedException)
    }

    @Test
    fun wrongPasswordIsAPlainFailure() {
        val b = object : AuthBackend {
            override fun begin(): BegunAuth = throw AuthStepException(EResult.InvalidPassword, "x")
            override fun poll(): AuthTokens? = fail("no poll expected").let { null }
            override fun sendCode(code: String, kind: GuardKind) {}
            override fun reconnect() {}
        }
        val e = expectFailure { flow(b, Recorder()).run() }
        assertEquals(AuthMessages.describe(EResult.InvalidPassword), e.message)
    }

    @Test
    fun authResultsMapToPlainMessages() {
        val app = AuthMessages.describe(EResult.TwoFactorCodeMismatch)
        assertEquals("That code was not accepted. Wait for a new code in the Steam app and try again.", app)
        assertTrue(AuthMessages.describe(EResult.InvalidLoginAuthCode).contains("email"))
        assertTrue(AuthMessages.describe(EResult.InvalidPassword).contains("password"))
        assertTrue(AuthMessages.describe(EResult.Expired).contains("expired"))
        assertTrue(AuthMessages.describe(EResult.FileNotFound).contains("declined in the Steam app"))
        assertEquals(AuthMessages.describe(EResult.RateLimitExceeded), AuthMessages.describe(EResult.AccountLoginDeniedThrottle))
        assertTrue(AuthMessages.describe(EResult.RateLimitExceeded).contains("Wait"))
        assertEquals(AuthMessages.describe(EResult.ServiceUnavailable), AuthMessages.describe(EResult.Timeout))
        assertEquals(AuthMessages.CONNECTION_LOST, AuthMessages.describe(EResult.NoConnection))
        assertEquals("Connection to Steam was lost while waiting. Try again.", AuthMessages.CONNECTION_LOST)
        assertNotEquals(AuthMessages.describe(EResult.Expired), AuthMessages.describe(EResult.FileNotFound))
        assertTrue(AuthMessages.describe(EResult.Fail).contains("Fail"))
        assertTrue(AuthMessages.describe(null).isNotBlank())
        // Every message is a sentence that ends with a full stop and has no exception text.
        for (r in EResult.values()) {
            val m = AuthMessages.describe(r)
            assertTrue(m, m.endsWith("."))
            assertTrue(m, !m.contains("Exception"))
        }
    }

    private fun expectFailure(block: () -> Unit): AuthFailure {
        try {
            block()
        } catch (e: AuthFailure) {
            return e
        }
        fail("expected AuthFailure")
        throw IllegalStateException()
    }
}
