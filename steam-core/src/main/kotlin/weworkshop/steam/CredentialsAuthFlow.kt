package weworkshop.steam

import `in`.dragonbra.javasteam.enums.EResult
import java.io.IOException
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/** The Steam Guard methods Steam can offer for a credentials sign-in. */
enum class GuardKind {
    /** No Steam Guard: Steam finishes the sign-in on the next poll. */
    NONE,
    /** Approve the sign-in in the Steam mobile app. */
    APPROVE_IN_APP,
    /** A code from the Steam mobile app (TOTP). */
    APP_CODE,
    /** A code Steam sends by email. */
    EMAIL_CODE,
    /** Click the link in an email from Steam. */
    EMAIL_LINK,
    /** Something this program doesn't know how to handle. */
    OTHER,
}

/** What Steam answered to BeginAuthSessionViaCredentials. */
data class BegunAuth(val guards: List<GuardKind>, val emailHint: String?, val pollIntervalSec: Float)

/** The tokens of a finished sign-in. */
data class AuthTokens(val accountName: String, val refreshToken: String, val accessToken: String?)

/** Steam answered an auth request with a result other than OK. */
class AuthStepException(val result: EResult, message: String) : Exception("$message: $result")

/** The connection to Steam is gone (or a request got no answer), so the request may not have reached Steam. */
class ConnectionLostException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A sign-in that ended without tokens. [message] is a plain sentence that says what to do. */
class AuthFailure(message: String, val result: EResult? = null, cause: Throwable? = null) : Exception(message, cause)

/**
 * The Steam requests one credentials sign-in needs. [SteamSession.credentialsBackend] is the real
 * one; tests use a fake. The backend holds the password only for the lifetime of the attempt.
 */
interface AuthBackend {
    /** BeginAuthSessionViaCredentials. Starting again replaces the previous session. */
    fun begin(): BegunAuth

    /** PollAuthSessionStatus once. Null while the sign-in is not finished. */
    fun poll(): AuthTokens?

    /** UpdateAuthSessionWithSteamGuardCode. */
    fun sendCode(code: String, kind: GuardKind)

    /** Drops the current connection (if any) and connects again. Throws if that fails. */
    fun reconnect()

    /** The attempt is over (whatever the outcome): forget the session and the password. */
    fun release() {}
}

/** What the sign-in tells the user. All calls come from the thread running [CredentialsAuthFlow.run]. */
interface AuthListener {
    /** Waiting for the user to approve in the Steam app ([how] = APPROVE_IN_APP) or by email link (EMAIL_LINK). */
    fun waitingForApproval(how: GuardKind, codeAlternative: GuardKind?)

    /** Waiting for a code of [kind]. [previousRejected]: Steam refused the last code. */
    fun codeNeeded(kind: GuardKind, emailHint: String?, previousRejected: Boolean)

    fun checkingCode()

    /**
     * The connection dropped; the flow is connecting again and will continue the same sign-in.
     * The prompt shown before stays valid.
     */
    fun reconnecting()

    fun log(line: String)
}

/**
 * Steam's credentials sign-in (IAuthenticationService), driven by us instead of JavaSteam's
 * AuthSession.pollingWaitForResult.
 *
 * Why not JavaSteam's loop (1.8.0, AuthSession.kt): while it waits for a code it sends nothing,
 * and over WebSocket JavaSteam drops a connection that has received nothing for 30 s
 * (WebSocketConnection.kt startConnectionMonitoring), so the code is then sent on a dead
 * connection (AsyncJobFailedException). When it waits for approval it polls with
 * delay(pollingInterval.toLong()), which treats Steam's interval in seconds (5.0) as
 * milliseconds. Steam sends no heartbeat before logon (CMClient starts it in
 * handleLogOnResponse), so polling is the only traffic.
 *
 * This flow polls PollAuthSessionStatus at Steam's interval the whole time, also while
 * waiting for a code, like Steam's own clients do (node-steam-session does the same), so an
 * approval in the Steam app is noticed even while a code is asked for, and the WebSocket
 * watchdog sees traffic. That alone is not enough: Steam stops serving a connection that has
 * not logged on about a minute after it was opened (see SteamSession.refreshIfOld), so the
 * backend opens a fresh connection when the current one gets old, and when a request fails
 * because the connection is gone, the flow reconnects. Either way the same auth session
 * continues: Steam identifies it by client_id + request_id, not by the connection (tested
 * with a QR auth session polled on a second CM server after a reconnect). If Steam no longer
 * knows the session right after a reconnect, the flow starts a new one once (the backend
 * still has the password for this attempt; it is never stored).
 *
 * A wrong code is asked for again in the same session, up to [maxCodeRejections] times.
 */
class CredentialsAuthFlow(
    private val backend: AuthBackend,
    private val listener: AuthListener,
    private val preferCode: Boolean,
    private val maxWaitMillis: Long = 15 * 60 * 1000L,
    private val minPollMillis: Long = 1000,
    private val maxPollMillis: Long = 10_000, // well below the 30 s WebSocket watchdog
    private val maxReconnects: Int = 5,
    private val reconnectDelaysMillis: List<Long> = listOf(1000, 3000, 5000, 10_000, 20_000),
    private val maxCodeRejections: Int = 5,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val codes = LinkedBlockingDeque<String>()

    @Volatile private var cancelled = false
    private var reconnects = 0

    /** The code kind the flow accepts right now, or null when no code is possible. */
    @Volatile var codeKind: GuardKind? = null
        private set

    /** Hands a code to the running flow. False if this sign-in can't use a code. */
    fun submitCode(code: String): Boolean {
        val c = code.trim()
        if (c.isEmpty() || codeKind == null || cancelled) return false
        codes.offer(c)
        return true
    }

    /** Stops the flow within a moment; [run] then throws InterruptedException. */
    fun cancel() {
        cancelled = true
        codes.offer(CANCEL)
    }

    /** Runs the sign-in to the end. Blocks. Throws [AuthFailure] with a plain message, or InterruptedException. */
    fun run(): AuthTokens = try {
        runSteps()
    } finally {
        codeKind = null
        codes.clear()
        backend.release()
    }

    private fun runSteps(): AuthTokens {
        val deadline = clock() + maxWaitMillis
        reconnects = 0
        var restarted = false
        var rejections = 0
        var transientErrors = 0
        var justReconnected = false

        var begun = beginWithReconnect()
        var intervalMs = intervalOf(begun)
        announce(begun, previousRejected = false)
        var nextPollAt = clock() // poll at once: for GuardKind.NONE that already finishes

        while (true) {
            checkCancelled()
            if (clock() >= deadline) {
                throw AuthFailure(AuthMessages.WAITED_TOO_LONG)
            }
            val waitMs = (nextPollAt - clock()).coerceAtLeast(0)
            val code = if (waitMs > 0) codes.poll(waitMs, TimeUnit.MILLISECONDS) else codes.poll()
            checkCancelled()
            val kind = codeKind
            try {
                if (code != null) {
                    if (kind == null) continue
                    listener.checkingCode()
                    listener.log("Steam Guard: sending the code")
                    try {
                        backend.sendCode(code, kind)
                    } catch (e: ConnectionLostException) {
                        codes.offerFirst(code) // it may not have reached Steam; send it again after reconnecting
                        throw e
                    }
                    listener.log("Steam Guard: code accepted, waiting for Steam to finish the sign-in")
                    nextPollAt = clock()
                    continue
                }
                val tokens = backend.poll()
                transientErrors = 0
                if (justReconnected) {
                    justReconnected = false
                    reconnects = 0 // the budget is for one outage, not the whole wait
                    listener.log("Auth: the sign-in request is still valid after reconnecting")
                }
                if (tokens != null) return tokens
                nextPollAt = clock() + intervalMs
            } catch (e: ConnectionLostException) {
                listener.log("Auth: connection to Steam lost (${e.message}); reconnecting to continue the same sign-in")
                reconnect(e)
                justReconnected = true
                nextPollAt = clock()
            } catch (e: AuthStepException) {
                when {
                    code != null && e.result in CODE_REJECTED -> {
                        rejections++
                        listener.log("Steam Guard: the code was not accepted (${e.result}), rejection $rejections of $maxCodeRejections")
                        if (rejections >= maxCodeRejections) throw AuthFailure(AuthMessages.TOO_MANY_CODES, e.result, e)
                        listener.codeNeeded(kind!!, begun.emailHint, previousRejected = true)
                    }
                    e.result in SESSION_GONE && justReconnected && !restarted -> {
                        // Steam dropped the request while we were away; nothing the user did.
                        restarted = true
                        justReconnected = false
                        listener.log("Auth: Steam no longer knows the sign-in request (${e.result}) after reconnecting; starting a new one")
                        codes.clear()
                        begun = beginWithReconnect()
                        intervalMs = intervalOf(begun)
                        announce(begun, previousRejected = false)
                        nextPollAt = clock() + intervalMs
                    }
                    e.result in TRANSIENT && transientErrors < 3 -> {
                        transientErrors++
                        listener.log("Auth: Steam answered ${e.result}; trying again")
                        if (code != null) codes.offerFirst(code)
                        nextPollAt = clock() + intervalMs
                    }
                    else -> throw AuthFailure(AuthMessages.describe(e.result), e.result, e)
                }
            }
        }
    }

    private fun checkCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) throw InterruptedException("sign-in cancelled")
    }

    /** Waits a little, then reconnects. Gives up with [AuthMessages.CONNECTION_LOST] after [maxReconnects]. */
    private fun reconnect(cause: Exception) {
        if (reconnects >= maxReconnects) throw AuthFailure(AuthMessages.CONNECTION_LOST, cause = cause)
        val delay = reconnectDelaysMillis.getOrElse(reconnects) { reconnectDelaysMillis.lastOrNull() ?: 1000L }
        reconnects++
        listener.reconnecting()
        val until = clock() + delay
        while (clock() < until) {
            checkCancelled()
            Thread.sleep(minOf(200L, (until - clock()).coerceAtLeast(1)))
        }
        checkCancelled()
        try {
            backend.reconnect()
            listener.log("Auth: reconnected")
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            // The next request fails fast with ConnectionLostException and we come back here.
            listener.log("Auth: reconnecting failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** BeginAuthSessionViaCredentials; on a lost connection reconnects and tries again. */
    private fun beginWithReconnect(): BegunAuth {
        while (true) {
            checkCancelled()
            try {
                return backend.begin()
            } catch (e: ConnectionLostException) {
                listener.log("Auth: connection to Steam lost while starting (${e.message}); reconnecting")
                reconnect(e)
            } catch (e: AuthStepException) {
                throw AuthFailure(AuthMessages.describe(e.result), e.result, e)
            }
        }
    }

    private fun intervalOf(b: BegunAuth): Long {
        val ms = if (b.pollIntervalSec.isFinite() && b.pollIntervalSec > 0) (b.pollIntervalSec * 1000).toLong() else 5000L
        return ms.coerceIn(minPollMillis, maxPollMillis)
    }

    private fun codeAlternative(b: BegunAuth): GuardKind? =
        b.guards.firstOrNull { it == GuardKind.APP_CODE } ?: b.guards.firstOrNull { it == GuardKind.EMAIL_CODE }

    /** Decides how the user confirms and tells the listener. */
    private fun announce(b: BegunAuth, previousRejected: Boolean) {
        listener.log("Auth: Steam offers ${b.guards.joinToString()}; polling every ${intervalOf(b)} ms")
        val code = codeAlternative(b)
        val approve = b.guards.firstOrNull { it == GuardKind.APPROVE_IN_APP || it == GuardKind.EMAIL_LINK }
        codeKind = code
        when {
            b.guards.isEmpty() || GuardKind.NONE in b.guards -> listener.log("Auth: no Steam Guard confirmation needed")
            approve == GuardKind.APPROVE_IN_APP && (!preferCode || code == null) -> {
                if (preferCode) listener.log("Steam Guard: a code was asked for, but Steam only offers approval in the Steam app")
                listener.log("Steam Guard: waiting for approval in the Steam app" + if (code != null) " (a code also works)" else "")
                listener.waitingForApproval(GuardKind.APPROVE_IN_APP, code)
            }
            code != null -> {
                listener.log("Steam Guard: asking for a " + if (code == GuardKind.APP_CODE) "code from the Steam app" else "code sent by email")
                listener.codeNeeded(code, b.emailHint, previousRejected)
            }
            approve == GuardKind.EMAIL_LINK -> {
                listener.log("Steam Guard: waiting for the link in Steam's email to be clicked")
                listener.waitingForApproval(GuardKind.EMAIL_LINK, null)
            }
            else -> throw AuthFailure(AuthMessages.UNSUPPORTED_GUARD)
        }
    }

    companion object {
        private const val CANCEL = "\u0000cancel"

        /** UpdateAuthSessionWithSteamGuardCode results that mean "wrong code, the session is still alive". */
        val CODE_REJECTED: Set<EResult> = setOf(EResult.TwoFactorCodeMismatch, EResult.InvalidLoginAuthCode)

        /** Steam no longer has the auth session. */
        val SESSION_GONE: Set<EResult> = setOf(EResult.FileNotFound, EResult.Expired)

        val TRANSIENT: Set<EResult> = setOf(EResult.ServiceUnavailable, EResult.Busy, EResult.TryAnotherCM, EResult.Timeout)
    }
}

/** Plain-language messages for sign-in results: what happened and what to do. */
object AuthMessages {
    const val CONNECTION_LOST = "Connection to Steam was lost while waiting. Try again."
    const val WAITED_TOO_LONG = "The sign-in waited too long and was stopped. Try again."
    const val TOO_MANY_CODES = "Steam did not accept several codes in a row. Sign in again and use the newest code."
    const val UNSUPPORTED_GUARD = "Steam asked for a kind of Steam Guard confirmation this app can't handle yet."

    fun describe(result: EResult?): String = when (result) {
        EResult.InvalidPassword ->
            "Steam says the username or password is wrong. Check both and try again."
        EResult.TwoFactorCodeMismatch ->
            "That code was not accepted. Wait for a new code in the Steam app and try again."
        EResult.InvalidLoginAuthCode ->
            "That code was not accepted. Use the code from the newest email from Steam and try again."
        EResult.Expired ->
            "The sign-in request expired. Sign in again."
        EResult.FileNotFound ->
            "Steam no longer knows this sign-in request: it expired, or it was declined in the Steam app. Sign in again."
        EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle ->
            "Too many sign-in attempts. Wait about 30 minutes before trying again."
        EResult.ServiceUnavailable, EResult.Busy, EResult.TryAnotherCM, EResult.Timeout ->
            "Steam is not available right now. Try again in a few minutes."
        EResult.NoConnection ->
            CONNECTION_LOST
        EResult.AccessDenied ->
            "Steam denied the sign-in."
        EResult.AccountDisabled, EResult.AccountLockedDown, EResult.Banned ->
            "Steam reports a problem with this account ($result). Check it in the Steam app."
        null -> "The sign-in failed for an unknown reason. Try again."
        else -> "Steam refused the sign-in ($result). Try again."
    }
}
