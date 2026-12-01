package weworkshop.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import `in`.dragonbra.javasteam.steam.authentication.AuthSession
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.AuthenticationException
import `in`.dragonbra.javasteam.steam.authentication.CredentialsAuthSession
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_GetDetails_Request
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import `in`.dragonbra.javasteam.steam.steamclient.AsyncJobFailedException
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import `in`.dragonbra.javasteam.steam.discovery.ServerQuality
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackMsg
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** Result of a logon attempt. [ok] is true only for EResult.OK. */
data class LogOnOutcome(val result: EResult, val extendedResult: EResult?, val steamId: String?) {
    val ok: Boolean get() = result == EResult.OK

    /** e.g. "OK" or "AccountLogonDenied / InvalidPassword" (extended result only when it says something). */
    val describe: String
        get() = result.toString() + (extendedResult?.takeIf { it != EResult.Invalid && it != result }?.let { " / $it" } ?: "")
}

/** The parts of a Workshop item's details that matter for downloading and diagnostics. */
data class WorkshopItemInfo(
    val result: EResult,
    val title: String,
    val consumerAppId: Int,
    val fileType: Int,
    val fileSize: Long,
    val manifestId: Long,
    val timeUpdated: Long,
    val banned: Boolean,
)

/**
 * One connection to a Steam CM server.
 *
 * JavaSteam delivers events (connected, logged on, licenses, ...) as callbacks that only
 * fire while someone calls CallbackManager.runWaitCallbacks. This class runs that loop on a
 * daemon thread and turns the callbacks into futures, so callers can write plain blocking
 * code: connect(), then one of the logOn methods, then close().
 *
 * Nothing here prints or stores secrets; the refresh token is returned to the caller.
 */
class SteamSession(
    /**
     * Shared by the sessions of one process (the app), so the CM server list and its
     * bad-server marks carry over: a connect that timed out makes the next session pick
     * another server. Null: JavaSteam's default, a fresh list per session (CLI).
     */
    configuration: SteamConfiguration? = null,
    private val log: (String) -> Unit = {},
) : Closeable {

    val client = if (configuration != null) SteamClient(configuration) else SteamClient()
    private val manager = CallbackManager(client)
    private val steamUser: SteamUser = requireNotNull(client.getHandler(SteamUser::class.java))

    // Replaced by reconnect(); callbacks always complete the current ones.
    @Volatile private var connected = CompletableFuture<Unit>()
    @Volatile private var disconnected = CompletableFuture<Boolean>()
    @Volatile private var loggedOn = CompletableFuture<LoggedOnCallback>()
    @Volatile private var licenses = CompletableFuture<List<License>>()

    @Volatile private var pumping = true
    // The auth request in progress and the running sign-in, so close() can cancel them from another thread.
    @Volatile private var pendingAuth: CompletableFuture<*>? = null
    @Volatile private var activeFlow: CredentialsAuthFlow? = null
    @Volatile private var closing = false
    @Volatile private var connectedAtNanos = 0L
    private val subscriptions = mutableListOf<Closeable>()
    private val pumpThread = Thread({
        while (pumping) {
            try {
                manager.runWaitCallbacks(250L)
            } catch (e: Exception) {
                log("callback error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }, "steam-callbacks").apply { isDaemon = true }

    init {
        subscriptions += manager.subscribe(ConnectedCallback::class.java) {
            connectedAtNanos = System.nanoTime()
            connected.complete(Unit)
        }
        subscriptions += manager.subscribe(DisconnectedCallback::class.java) { cb ->
            // Unblock anyone still waiting for a step that can no longer happen.
            log("disconnected from Steam" + if (cb.isUserInitiated) "" else " (not by us)")
            val gone = IOException("disconnected from Steam")
            connected.completeExceptionally(gone)
            loggedOn.completeExceptionally(gone)
            licenses.completeExceptionally(gone)
            disconnected.complete(cb.isUserInitiated)
        }
        subscriptions += manager.subscribe(LoggedOnCallback::class.java) { cb -> loggedOn.complete(cb) }
        subscriptions += manager.subscribe(LoggedOffCallback::class.java) { cb -> log("logged off by Steam: ${cb.result}") }
        subscriptions += manager.subscribe(LicenseListCallback::class.java) { cb ->
            if (cb.result == EResult.OK) {
                licenses.complete(cb.licenseList)
            } else {
                licenses.completeExceptionally(IOException("license list request failed: ${cb.result}"))
            }
        }
        pumpThread.start()
    }

    /** Connects to a CM server picked by JavaSteam (it fetches the server list over HTTPS first). */
    fun connect(timeoutSec: Long = 30) {
        log("connecting to Steam...")
        // Pick the server ourselves (the same choice JavaSteam's connect() makes) so a
        // server that doesn't answer in time can be marked bad for the next attempt.
        val server = try {
            client.servers.getNextServerCandidate(client.configuration.protocolTypes)
        } catch (e: Exception) {
            null // no server list (offline?): JavaSteam's own connect() reports it as a disconnect
        }
        if (server != null) client.connect(server) else client.connect()
        try {
            await(connected, timeoutSec, "connect to Steam")
        } catch (e: IOException) {
            if (server != null && !connected.isDone) {
                runCatching { client.servers.tryMark(server.endpoint, server.protocolTypes, ServerQuality.BAD) }
                log("no answer from ${server.endpoint}; marked it as bad")
            }
            throw e
        }
        log("connected to ${client.currentEndpoint}")
    }

    /** Anonymous logon: no account; enough for Workshop queries (see README) but not for Wallpaper Engine downloads. */
    fun logOnAnonymous(timeoutSec: Long = 30): LogOnOutcome {
        steamUser.logOnAnonymous()
        return awaitLogOn(timeoutSec)
    }

    /**
     * Logs on with a refresh token saved from an earlier [credentialsFlow].
     * No password and no Steam Guard prompt are involved.
     */
    fun logOnWithRefreshToken(
        accountName: String,
        refreshToken: String,
        timeoutSec: Long = 30,
        loginId: Int = LOGIN_ID,
    ): LogOnOutcome {
        // After a long Steam Guard wait the connection may be too old to be served (see below).
        if (connectionAgeSec() > LOGON_MAX_AGE_SEC) reconnect()
        val details = LogOnDetails(
            username = accountName,
            accessToken = refreshToken, // JavaSteam calls it accessToken, but it takes the refresh token
            shouldRememberPassword = true,
            // A fixed non-zero id so we don't kick another Steam client on the same IPs.
            // Each front end uses its own, so the CLI and the app can be signed in at once.
            loginID = loginId,
        )
        steamUser.logOn(details)
        return awaitLogOn(timeoutSec)
    }

    /** Seconds since the current connection was established. */
    fun connectionAgeSec(): Long = (System.nanoTime() - connectedAtNanos) / 1_000_000_000

    /**
     * Steam's CM servers stop serving a connection that has not logged on about 60 s after it
     * was opened: in tests (anonymous QR auth sessions, Nov 2026) WebSocket connections were
     * closed by the server 62-70 s after connecting, however often we polled, and TCP
     * connections stayed open but requests sent after ~60 s got no answer. So before each auth
     * request on an older connection we connect again; the auth session itself lives on.
     */
    private fun refreshIfOld() {
        if (client.isConnected && connectionAgeSec() < AUTH_MAX_AGE_SEC) return
        log("auth: opening a fresh connection (Steam serves connections that are not signed in for about a minute)")
        try {
            reconnect()
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw ConnectionLostException("reconnecting failed: ${e.message}", e)
        }
    }

    /**
     * Drops the connection if there still is one and connects again, on the same SteamClient,
     * so a credentials auth session begun earlier can be continued. Only for use before logon.
     */
    fun reconnect(timeoutSec: Long = 30) {
        log("reconnecting to Steam...")
        reconnectCount++
        if (client.isConnected) {
            client.disconnect()
            try {
                disconnected.get(5, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                throw e // a cancelled sign-in: don't go on to connect
            } catch (_: Exception) {
                // connect() below drops the old connection anyway
            }
        }
        // Cancelled or closed meanwhile: connecting now would wait for a callback pump that
        // close() has stopped, or leave a connection open after close().
        if (Thread.interrupted()) throw InterruptedException("reconnect cancelled")
        if (closing) throw IOException("the Steam session was closed")
        connected = CompletableFuture()
        disconnected = CompletableFuture()
        loggedOn = CompletableFuture()
        licenses = CompletableFuture()
        connect(timeoutSec)
        if (closing) {
            runCatching { client.disconnect() }
            throw IOException("the Steam session was closed")
        }
    }

    /**
     * Creates the sign-in for [username] and [password] with Steam's modern credentials auth
     * (IAuthenticationService); see [CredentialsAuthFlow] for how it waits for Steam Guard.
     * Call run() on the result (blocking) and submitCode() from the UI. The flow does not log
     * on; call [logOnWithRefreshToken] with its tokens.
     *
     * [password] is copied only into the String JavaSteam needs for encrypting it, which is
     * dropped when the flow ends (AuthBackend.release); the caller wipes the array.
     */
    fun credentialsFlow(
        username: String,
        password: CharArray,
        deviceName: String,
        preferCode: Boolean,
        listener: AuthListener,
    ): CredentialsAuthFlow {
        val details = AuthSessionDetails().apply {
            this.username = username
            this.password = String(password)
            this.persistentSession = true // long-lived refresh token, like "remember me"
            this.deviceFriendlyName = deviceName
            this.authenticator = null // we drive Steam Guard ourselves
        }
        val backend = SessionBackend(
            beginWhat = "start the sign-in",
            onRelease = { details.password = null }, // the attempt is over; don't keep the password around
        ) { client.authentication.beginAuthSessionViaCredentials(details).thenApply<AuthSession> { it } }
        return CredentialsAuthFlow(backend, listener, preferCode).also { activeFlow = it }
    }

    /**
     * Account-free test of the waiting machinery: begins a QR auth session (nobody scans it)
     * and runs the same flow on it, polling and reconnecting, until [seconds] have passed. It
     * then ends with [AuthMessages.WAITED_TOO_LONG]; any other outcome means the wait broke.
     */
    fun qrProbeFlow(seconds: Long, listener: AuthListener): CredentialsAuthFlow {
        val details = AuthSessionDetails().apply { deviceFriendlyName = "connection test" }
        val backend = SessionBackend("start a QR session", onRelease = {}) {
            client.authentication.beginAuthSessionViaQR(details).thenApply<AuthSession> { it }
        }
        return CredentialsAuthFlow(backend, listener, preferCode = false, maxWaitMillis = seconds * 1000)
            .also { activeFlow = it }
    }

    /** Number of reconnects so far (for tests and the log). */
    @Volatile var reconnectCount = 0
        private set

    /** [AuthBackend] on one JavaSteam auth session, begun by [start]. */
    private inner class SessionBackend(
        private val beginWhat: String,
        private val onRelease: () -> Unit,
        private val start: () -> CompletableFuture<AuthSession>,
    ) : AuthBackend {
        private var session: AuthSession? = null

        override fun begin(): BegunAuth {
            refreshIfOld()
            val s = authCall(beginWhat) { start() }
            session = s
            val confirmations = s.allowedConfirmations
            return BegunAuth(
                guards = confirmations.map { guardKindOf(it.confirmationType) },
                emailHint = confirmations.firstOrNull {
                    it.confirmationType == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode
                }?.associatedMessage,
                pollIntervalSec = s.pollingInterval,
            )
        }

        override fun poll(): AuthTokens? {
            val s = checkNotNull(session) { "no auth session" }
            refreshIfOld()
            val r = authCall("check the sign-in") { s.pollAuthSessionStatus() } ?: return null
            return AuthTokens(r.accountName, r.refreshToken, r.accessToken)
        }

        override fun sendCode(code: String, kind: GuardKind) {
            val s = checkNotNull(session as? CredentialsAuthSession) { "no credentials auth session" }
            val type = when (kind) {
                GuardKind.EMAIL_CODE -> EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode
                else -> EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode
            }
            refreshIfOld()
            // JavaSteam treats DuplicateRequest (already confirmed) as success too.
            authCall("send the Steam Guard code") { s.sendSteamGuardCode(code, type) }
        }

        override fun reconnect() = this@SteamSession.reconnect()

        override fun release() {
            session = null
            onRelease()
            activeFlow = null
        }
    }

    /**
     * Runs one auth request and translates its failure: a result from Steam becomes
     * [AuthStepException]; no connection, a failed job or no answer within [timeoutSec]
     * becomes [ConnectionLostException], which the flow answers by reconnecting.
     */
    private fun <T> authCall(what: String, timeoutSec: Long = 20, start: () -> CompletableFuture<T>): T {
        if (!client.isConnected) throw ConnectionLostException("not connected when trying to $what")
        val f = start()
        pendingAuth = f
        try {
            return f.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            f.cancel(true)
            throw ConnectionLostException("no answer from Steam within ${timeoutSec}s when trying to $what")
        } catch (e: java.util.concurrent.CancellationException) {
            // On a disconnect JavaSteam cancels every pending request (AsyncJobManager.cancelPendingJobs).
            if (closing || Thread.currentThread().isInterrupted) throw e
            throw ConnectionLostException("request to $what was dropped" + if (client.isConnected) "" else " (disconnected)", e)
        } catch (e: ExecutionException) {
            val c = e.cause ?: e
            val r = (c as? AuthenticationException)?.result
            when {
                r != null -> throw AuthStepException(r, "Steam refused to $what")
                c is AuthenticationException -> throw AuthFailure(AuthMessages.describe(null), null, c)
                c is AsyncJobFailedException || c is IOException || c is java.util.concurrent.CancellationException ->
                    throw ConnectionLostException(
                        "request to $what failed" + if (client.isConnected) " (no valid answer)" else " (disconnected)", c,
                    )
                else -> throw c
            }
        } finally {
            pendingAuth = null
        }
    }

    /** SteamID64 of the logged-on account (anonymous accounts too), or null before a successful logon. */
    val steamId: String?
        get() = loggedOn.takeIf { it.isDone && !it.isCompletedExceptionally }?.getNow(null)
            ?.takeIf { it.result == EResult.OK }?.clientSteamID?.render()

    /**
     * Completes with true (we disconnected) or false (Steam or the network did) when the
     * current connection ends. A session is one-shot: after that, build a new one.
     */
    fun whenDisconnected(): CompletableFuture<Boolean> = disconnected

    /** Subscribes to a JavaSteam callback on this session's callback thread (e.g. persona state). */
    fun <T : CallbackMsg> subscribe(type: Class<T>, handler: (T) -> Unit): Closeable =
        manager.subscribe(type) { handler(it) }.also { synchronized(subscriptions) { subscriptions += it } }

    /** True while connected and logged on (OK). */
    val isLoggedOn: Boolean
        get() = client.isConnected && !disconnected.isDone &&
            loggedOn.isDone && !loggedOn.isCompletedExceptionally && loggedOn.getNow(null)?.result == EResult.OK

    /**
     * Asks Steam (PublishedFile.GetDetails over the CM connection, no Web API key) for one
     * Workshop item. Returns null when Steam returns no entry for it.
     */
    fun getWorkshopItemInfo(appId: Int, pubFileId: Long, timeoutSec: Long = 30): WorkshopItemInfo? {
        val unified = requireNotNull(client.getHandler(SteamUnifiedMessages::class.java))
        val service = unified.createService(PublishedFile::class.java)
        val request = CPublishedFile_GetDetails_Request.newBuilder()
            .setAppid(appId)
            .addPublishedfileids(pubFileId)
            .build()
        val response = await(service.getDetails(request).toFuture(), timeoutSec, "get Workshop item details")
        if (response.result != EResult.OK) throw IOException("item details request failed: ${response.result}")
        val d = response.body.publishedfiledetailsList.firstOrNull() ?: return null
        return WorkshopItemInfo(
            result = EResult.from(d.result),
            title = d.title,
            consumerAppId = d.consumerAppid,
            fileType = d.fileType,
            fileSize = d.fileSize,
            manifestId = d.hcontentFile,
            timeUpdated = d.timeUpdated.toLong() and 0xffffffffL,
            banned = d.banned,
        )
    }

    /** Waits for the license list Steam sends right after a non-anonymous logon. */
    fun awaitLicenses(timeoutSec: Long = 30): List<License> = await(licenses, timeoutSec, "receive license list")

    /** Logs off and disconnects, waiting a few seconds for the disconnect to be acknowledged. */
    override fun close() {
        closing = true
        activeFlow?.cancel()
        pendingAuth?.cancel(true)
        try {
            if (client.isConnected) {
                if (loggedOn.isDone && !loggedOn.isCompletedExceptionally) steamUser.logOff()
                client.disconnect()
                disconnected.get(5, TimeUnit.SECONDS)
            }
        } catch (_: Exception) {
            // best effort: we are shutting down anyway
        } finally {
            pumping = false
            synchronized(subscriptions) { subscriptions.forEach { runCatching { it.close() } } }
        }
    }

    private fun awaitLogOn(timeoutSec: Long): LogOnOutcome {
        val cb = await(loggedOn, timeoutSec, "log on")
        return LogOnOutcome(cb.result, cb.extendedResult, cb.clientSteamID?.render())
    }

    companion object {
        const val LOGIN_ID = 0x57450001

        /** See [refreshIfOld]. */
        const val AUTH_MAX_AGE_SEC = 45L
        const val LOGON_MAX_AGE_SEC = 30L

        fun guardKindOf(t: EAuthSessionGuardType): GuardKind = when (t) {
            EAuthSessionGuardType.k_EAuthSessionGuardType_None -> GuardKind.NONE
            EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation -> GuardKind.APPROVE_IN_APP
            EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode -> GuardKind.APP_CODE
            EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode -> GuardKind.EMAIL_CODE
            EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation -> GuardKind.EMAIL_LINK
            else -> GuardKind.OTHER
        }

        private fun <T> await(f: CompletableFuture<T>, timeoutSec: Long, what: String): T = try {
            f.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            throw IOException("timed out after ${timeoutSec}s waiting to $what")
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
}
