package weworkshop.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthPollResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_GetDetails_Request
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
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
class SteamSession(private val log: (String) -> Unit = {}) : Closeable {

    val client = SteamClient()
    private val manager = CallbackManager(client)
    private val steamUser: SteamUser = requireNotNull(client.getHandler(SteamUser::class.java))

    private val connected = CompletableFuture<Unit>()
    private val disconnected = CompletableFuture<Boolean>()
    private val loggedOn = CompletableFuture<LoggedOnCallback>()
    private val licenses = CompletableFuture<List<License>>()

    @Volatile private var pumping = true
    // The auth step in progress, so close() can cancel it from another thread.
    @Volatile private var pendingAuth: CompletableFuture<*>? = null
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
        subscriptions += manager.subscribe(ConnectedCallback::class.java) { connected.complete(Unit) }
        subscriptions += manager.subscribe(DisconnectedCallback::class.java) { cb ->
            // Unblock anyone still waiting for a step that can no longer happen.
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
        client.connect()
        await(connected, timeoutSec, "connect to Steam")
        log("connected to ${client.currentEndpoint}")
    }

    fun logOnAnonymous(timeoutSec: Long = 30): LogOnOutcome {
        steamUser.logOnAnonymous()
        return awaitLogOn(timeoutSec)
    }

    /**
     * Logs on with a refresh token saved from an earlier [authenticateWithCredentials].
     * No password and no Steam Guard prompt are involved.
     */
    fun logOnWithRefreshToken(
        accountName: String,
        refreshToken: String,
        timeoutSec: Long = 30,
        loginId: Int = LOGIN_ID,
    ): LogOnOutcome {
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

    /**
     * Runs Steam's modern credential auth flow (IAuthenticationService). Steam Guard is
     * handled by [authenticator]: JavaSteam asks it first whether to wait for approval in the
     * Steam mobile app, otherwise for an app (TOTP) or email code.
     *
     * Returns the account name and refresh token. Does not log on; call
     * [logOnWithRefreshToken] with the result to do that.
     *
     * Blocks until the user has confirmed or the auth session fails. The caller applies the
     * overall time limit. [close] from another thread cancels the wait (CancellationException).
     */
    fun authenticateWithCredentials(
        username: String,
        password: String,
        authenticator: IAuthenticator,
        deviceName: String,
    ): AuthPollResult {
        val details = AuthSessionDetails().apply {
            this.username = username
            this.password = password
            this.persistentSession = true // long-lived refresh token, like "remember me"
            this.deviceFriendlyName = deviceName
            this.authenticator = authenticator
        }
        try {
            val begin = client.authentication.beginAuthSessionViaCredentials(details)
            pendingAuth = begin
            val session = unwrap { begin.get() }
            val poll = session.pollingWaitForResult()
            pendingAuth = poll
            return unwrap { poll.get() }
        } finally {
            pendingAuth = null
        }
    }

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
            subscriptions.forEach { runCatching { it.close() } }
        }
    }

    private fun awaitLogOn(timeoutSec: Long): LogOnOutcome {
        val cb = await(loggedOn, timeoutSec, "log on")
        return LogOnOutcome(cb.result, cb.extendedResult, cb.clientSteamID?.render())
    }

    companion object {
        const val LOGIN_ID = 0x57450001

        private fun <T> await(f: CompletableFuture<T>, timeoutSec: Long, what: String): T = try {
            f.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            throw IOException("timed out after ${timeoutSec}s waiting to $what")
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }

        /** CompletableFuture.get() wraps the real error; hand the original to the caller. */
        private fun <T> unwrap(block: () -> T): T = try {
            block()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
}
