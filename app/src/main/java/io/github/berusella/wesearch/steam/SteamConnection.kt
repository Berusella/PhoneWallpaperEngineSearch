package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import weworkshop.steam.AuthFailure
import weworkshop.steam.AuthListener
import weworkshop.steam.CredentialsAuthFlow
import weworkshop.steam.GuardKind
import weworkshop.steam.RecordLine
import weworkshop.steam.SteamServiceException
import weworkshop.steam.WorkshopCatalog
import weworkshop.steam.WorkshopQuery
import java.io.IOException

/** withSession(requireUser = true) without a usable login. */
class NotSignedInException(message: String) : IOException(message)

/** Steam couldn't be reached after trying several servers. */
class SteamOfflineException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * A logged-on connection handed out by [SteamConnection.withSession]. Retained while a block
 * uses it; a replaced connection (sign-in, sign-out) is closed only once nobody uses it, so a
 * query in flight finishes on the old one.
 */
class Live internal constructor(
    val handle: SessionHandle,
    val user: Boolean,
    val licenses: List<License>,
    internal val epoch: Int,
    private val closer: (SessionHandle) -> Unit,
) {
    private var inUse = 0
    private var retired = false
    private var closed = false

    val catalog: WorkshopCatalog get() = handle.catalog

    @Synchronized
    internal fun retain(): Boolean {
        if (retired) return false
        inUse++
        return true
    }

    internal fun release() {
        val close = synchronized(this) {
            inUse--
            retired && inUse <= 0 && !closed && run { closed = true; true }
        }
        if (close) closer(handle)
    }

    /** Takes it out of service; closes it now or when the last user releases it. */
    internal fun retire() {
        val close = synchronized(this) {
            retired = true
            inUse <= 0 && !closed && run { closed = true; true }
        }
        if (close) closer(handle)
    }

    internal val isRetired: Boolean @Synchronized get() = retired

    /** When it became the live connection (clock ms); a drop soon after counts as a quick drop. */
    @Volatile internal var installedAt = 0L
}

/**
 * The process's one Steam connection (plan section 1, "Session ownership"). Browsing works on an
 * anonymous logon; with a saved login it logs on with the refresh token instead, and
 * downloads need that. Everything runs on [scope] (IO); the UI only reads the state flows.
 *
 * - [withSession] gives a block a logged-on connection, connecting first if needed. Logons are
 *   serialised by a mutex; queries run in parallel on one connection.
 * - A connect that fails or times out is retried on up to [connectAttempts] servers (the shared
 *   CM list marks a server that timed out as bad), then the link goes Offline and, while the UI
 *   is started or work is active, a background loop retries with [backoffMs].
 * - When Steam drops the connection it is rebuilt (a SteamSession is one-shot): at once while
 *   wanted, otherwise lazily before the next query.
 * - Password sign-in (Steam Guard) runs on its own connection; on success that connection
 *   replaces the anonymous one. Sign-out closes it and goes back to anonymous.
 * - A saved login Steam rejects is deleted (NeedsLogin); a passing failure keeps it (Offline).
 */
class SteamConnection(
    private val scope: CoroutineScope,
    private val factory: SessionFactory,
    private val tokens: LoginStore,
    private val log: (String) -> Unit,
    private val logError: (String, Throwable?) -> Unit = { m, _ -> log("ERROR $m") },
    private val addSecret: (String, String) -> Unit = { _, _ -> },
    /** Forgets every registered secret (sign-out). */
    private val clearSecrets: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val backoffMs: List<Long> = listOf(1_000, 3_000, 10_000, 30_000, 60_000),
    private val connectAttempts: Int = 3,
    private val connectTimeoutSec: Long = 15,
    private val logonTimeoutSec: Long = 30,
    /**
     * A password sign-in begins: the app is kept alive for it (background work: the foreground
     * service and a wake lock). The returned function is called once when the sign-in ends.
     */
    private val onSignInBegun: () -> (() -> Unit) = { {} },
    private val selfTests: Boolean = true,
) {
    private val mutex = Mutex()
    private val lock = Any()

    @Volatile private var live: Live? = null
    @Volatile private var epoch = 0
    @Volatile private var uiActive = false
    @Volatile private var reconnectJob: Job? = null
    /** Drops in a row that came within [QUICK_DROP_MS] of the logon; they reconnect with backoff. */
    @Volatile private var quickDrops = 0

    /** Set by the app: true while a download runs (keeps reconnecting in the background). */
    @Volatile var workActive: () -> Boolean = { false }

    private val _link = MutableStateFlow<LinkState>(LinkState.Down)
    val link: StateFlow<LinkState> = _link.asStateFlow()

    private val step = MutableStateFlow<SessionState?>(null)
    private val needsLogin = MutableStateFlow<String?>(null)
    private val _hasLogin = MutableStateFlow(tokens.exists())
    val hasLogin: StateFlow<Boolean> = _hasLogin.asStateFlow()

    val state: StateFlow<ConnState> = combine(_link, step, needsLogin, _hasLogin) { l, s, n, h -> ConnStates.of(l, s, n, h) }
        .stateIn(scope, SharingStarted.Eagerly, ConnStates.of(LinkState.Down, null, null, _hasLogin.value))

    /** Account messages ("Signed out ...", why a sign-in failed); shown on the account screen. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** The last failure in plain words, shown above the log. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** True from tapping Sign in until that attempt has completely finished and cleaned up. */
    private val _signingIn = MutableStateFlow(false)
    val signingIn: StateFlow<Boolean> = _signingIn.asStateFlow()

    /** What Settings -> Account shows. */
    val account: StateFlow<SessionState> = combine(state, _hasLogin, _notice) { s, h, n -> ConnStates.account(s, h, n) }
        .stateIn(scope, SharingStarted.Eagerly, SessionState.SignedOut())

    /** Reconnects so far (logged, and checked by the emulator test). */
    @Volatile var connects = 0
        private set

    /** Unknown token-logon failures in a row (see [LogonResults.UNKNOWN_LIMIT]). */
    @Volatile private var unknownFailures = 0
    /** The saved login is kept but not used until a sign-in or Retry (too many unknown failures). */
    @Volatile private var loginSetAside = false

    @Volatile private var authJob: Job? = null
    @Volatile private var authFlow: CredentialsAuthFlow? = null
    @Volatile private var selfTestDone = false

    fun setLastError(message: String?) {
        _lastError.value = message
    }

    // ---- lifecycle -----------------------------------------------------------------

    /** The activity is started (true) or stopped (false). Reconnecting runs only while wanted. */
    fun setUiActive(active: Boolean) {
        uiActive = active
        if (active) {
            if (usable(wantUser()) == null) kick()
        } else if (!workActive()) {
            reconnectJob?.cancel()
        }
    }

    /** The network came back: retry now instead of waiting for the backoff. */
    fun onNetworkAvailable() {
        val l = _link.value
        if ((l is LinkState.Offline || l is LinkState.Down) && wanted()) {
            log("Network available; connecting to Steam")
            kick()
        }
    }

    /** The offline banner's Retry: try to connect now if there is no usable connection. */
    fun retryNow() {
        if (usable(wantUser()) != null) return
        log("Retry: connecting to Steam now")
        kick()
    }

    private fun wanted() = uiActive || workActive()

    /**
     * What the reconnect loop and Retry aim for: the signed-in session while a usable saved
     * login exists, otherwise any. So a failed token logon next to a working anonymous
     * session is retried (with backoff) instead of staying Offline until that one drops.
     */
    private fun wantUser() = _hasLogin.value && !loginSetAside

    /** The link as the installed session says, or [otherwise] without a usable one. */
    private fun linkFromInstalled(otherwise: LinkState) {
        val l = usable(false)
        _link.value = if (l != null) LinkState.Up(l.user, l.licenses.size) else otherwise
    }

    // ---- sessions ------------------------------------------------------------------

    /**
     * Runs [block] with a logged-on connection. [requireUser]: the signed-in account (downloads);
     * otherwise any logon (browsing). Throws [NotSignedInException] or [SteamOfflineException].
     */
    suspend fun <T> withSession(requireUser: Boolean, block: suspend (Live) -> T): T {
        val l = acquire(requireUser)
        try {
            return block(l)
        } finally {
            l.release()
        }
    }

    private fun usable(requireUser: Boolean): Live? =
        live?.takeIf { !it.isRetired && it.handle.isLoggedOn && (!requireUser || it.user) }

    private suspend fun acquire(requireUser: Boolean): Live {
        usable(requireUser)?.let { if (it.retain()) return it }
        try {
            return mutex.withLock {
                usable(requireUser)?.let { if (it.retain()) return@withLock it }
                if (requireUser && !tokens.exists()) throw NotSignedInException("Not signed in to Steam")
                // Retained before it is installed, so a drop or a sign-out right after the
                // install can't take it away from this caller (it is closed after release).
                establish(requireUser, retainForCaller = true)
            }
        } catch (e: SteamOfflineException) {
            if (wanted() && reconnectJob?.isActive != true) kick(delayFirst = true)
            throw e
        }
    }

    /**
     * Connects and logs on (with the saved login if there is one). Caller holds [mutex].
     * With [retainForCaller] the result is already retained once for the caller.
     */
    private suspend fun establish(requireUser: Boolean, retainForCaller: Boolean = false): Live {
        var login: SavedLogin? = loadLogin(requireUser)
        if (requireUser && login == null) throw NotSignedInException(needsLogin.value ?: "Not signed in to Steam")
        var lastProblem = "no answer"
        var lastCause: Throwable? = null
        var attempt = 1
        while (attempt <= connectAttempts) {
            val myEpoch = epoch
            _link.value = LinkState.Connecting(attempt, login != null)
            val h = factory.create()
            connects++
            try {
                runInterruptible { h.connect(connectTimeoutSec) }
                val current = login
                val r = if (current != null) {
                    log("Logon with the saved refresh token")
                    runInterruptible { h.logOnWithToken(current.accountName, current.refreshToken, logonTimeoutSec) }
                } else {
                    runInterruptible { h.logOnAnonymous(logonTimeoutSec) }
                }
                log("Logon result${if (login == null) " (anonymous)" else ""}: ${r.describe}")
                if (!r.ok) {
                    closeQuietly(h)
                    if (login != null && r.result !in LogonResults.REJECTED && r.result !in LogonResults.TRANSIENT &&
                        countUnknownFailure("Steam answered the logon with ${r.describe}")
                    ) {
                        // Set aside: kept on disk, not used again until a sign-in or Retry.
                        if (requireUser) {
                            linkFromInstalled(LinkState.Down)
                            throw NotSignedInException(needsLogin.value ?: "Sign in again")
                        }
                        login = null
                        continue // same attempt number, anonymously
                    }
                    if (login != null && r.result in LogonResults.REJECTED) {
                        tokens.delete()
                        _hasLogin.value = false
                        unknownFailures = 0
                        val why = "Steam rejected the saved login (${r.describe}). Sign in again."
                        needsLogin.value = why
                        log("Steam rejected the saved login; it was deleted")
                        if (requireUser) {
                            linkFromInstalled(LinkState.Down)
                            throw NotSignedInException(why)
                        }
                        login = null
                        continue // same attempt number, anonymously
                    }
                    lastProblem = "Steam answered ${r.describe}"
                    attempt++
                    continue
                }
                if (login != null) unknownFailures = 0
                val lic = if (login != null) runInterruptible { h.awaitLicenses(logonTimeoutSec) } else emptyList()
                if (login != null) log("Licenses: ${lic.size}")
                val l = Live(h, user = login != null, licenses = lic, epoch = myEpoch, closer = ::closeLater)
                if (retainForCaller) check(l.retain()) // a new Live is never retired
                if (!install(l)) {
                    // Signed out while this logon ran: don't resurrect the old account.
                    closeQuietly(h)
                    if (requireUser) throw NotSignedInException("Signed out")
                    login = null
                    continue
                }
                return l
            } catch (e: CancellationException) {
                closeQuietly(h)
                // Nobody goes on connecting: don't leave the link on Connecting.
                linkFromInstalled(LinkState.Down)
                throw e
            } catch (e: NotSignedInException) {
                throw e
            } catch (e: Exception) {
                closeQuietly(h)
                lastProblem = describe(e)
                lastCause = e
                log("Connect attempt $attempt failed: $lastProblem")
                attempt++
            }
        }
        _link.value = LinkState.Offline(lastProblem, null)
        throw SteamOfflineException("Can't reach Steam ($lastProblem)", lastCause)
    }

    /**
     * The saved login, or null without one (or while it is set aside). Deletes it only when
     * it is definitely damaged; a failure that may pass keeps it: browsing goes on
     * anonymously, a download waits ([SteamOfflineException]) and the failure counts like an
     * unknown logon result.
     */
    private fun loadLogin(requireUser: Boolean): SavedLogin? {
        if (loginSetAside) return null
        val login = try {
            tokens.load()
        } catch (e: CorruptLoginException) {
            logError("The saved login could not be decrypted; deleting it", e)
            tokens.delete()
            _hasLogin.value = false
            needsLogin.value = "The saved login could not be read. Sign in again."
            return null
        } catch (e: Exception) {
            logError("The saved login could not be read right now; it is kept", e)
            if (!countUnknownFailure("reading the saved login failed (${e.javaClass.simpleName})") && requireUser) {
                throw SteamOfflineException("The saved login could not be read right now", e)
            }
            return null
        }
        _hasLogin.value = login != null
        if (login != null) {
            addSecret(login.refreshToken, "token")
            addSecret(login.accountName, "account")
        }
        return login
    }

    /**
     * Counts one unknown failure with the saved login. True when that reached the limit and
     * the login was set aside (needs-login shown, token kept).
     */
    private fun countUnknownFailure(what: String): Boolean {
        val n = ++unknownFailures
        if (n < LogonResults.UNKNOWN_LIMIT) {
            log("Saved login: $what; kept (unknown failure $n of ${LogonResults.UNKNOWN_LIMIT})")
            return false
        }
        loginSetAside = true
        needsLogin.value = "Steam keeps refusing the saved login ($what). Sign in again."
        log("Saved login: $what; $n unknown failures in a row, not using it until the next sign-in or Retry (it is kept)")
        return true
    }

    /** Makes [l] the live connection; the old one is retired. False if a sign-out happened since [l] began. */
    private fun install(l: Live): Boolean {
        val old: Live?
        synchronized(lock) {
            if (l.epoch != epoch) return false
            old = live
            live = l
        }
        l.installedAt = clock()
        _link.value = LinkState.Up(l.user, l.licenses.size)
        if (l.user) needsLogin.value = null
        old?.takeIf { it !== l }?.retire()
        l.handle.whenDisconnected().whenComplete { byUs, _ -> scope.launch { onDropped(l, byUs == true) } }
        if (l.user && selfTests) signedInSelfTest(l)
        return true
    }

    private fun onDropped(l: Live, byUs: Boolean) {
        synchronized(lock) {
            if (live !== l) return
            live = null
        }
        l.retire()
        _link.value = LinkState.Down
        // Steam can accept a logon and drop the session right away (the same account logging
        // on elsewhere with the same login id from the same address): reconnecting at once
        // would replace each other every second or two, so quick drops in a row back off.
        val quick = clock() - l.installedAt < QUICK_DROP_MS
        quickDrops = if (quick) quickDrops + 1 else 0
        if (!byUs) log("The Steam connection was lost" + if (wanted()) "; reconnecting" else "; reconnecting before the next request")
        if (wanted()) {
            if (quickDrops > 0) {
                val i = minOf(quickDrops - 1, backoffMs.lastIndex)
                log("The connection dropped ${(clock() - l.installedAt) / 1000} s after logging on ($quickDrops in a row); waiting ${backoffMs[i] / 1000} s")
                kick(delayFirst = true, startIndex = i)
            } else {
                kick()
            }
        }
    }

    /** (Re)starts the reconnect loop: now, or after backoff step [startIndex]. */
    private fun kick(delayFirst: Boolean = false, startIndex: Int = 0) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var i = if (delayFirst) startIndex else -1
            while (isActive) {
                if (i >= 0) {
                    val d = backoffMs[minOf(i, backoffMs.lastIndex)]
                    (_link.value as? LinkState.Offline)?.let { _link.value = it.copy(retryAt = clock() + d) }
                    delay(d)
                }
                if (!wanted()) return@launch
                if (usable(wantUser()) != null) return@launch
                try {
                    mutex.withLock { if (usable(wantUser()) == null) establish(requireUser = false) }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    i++
                }
            }
        }
    }

    private fun closeLater(h: SessionHandle) {
        scope.launch { closeQuietly(h) }
    }

    private fun closeQuietly(h: SessionHandle?) {
        try {
            h?.close()
        } catch (_: Exception) {
            // best effort
        }
    }

    // ---- password sign-in ----------------------------------------------------------

    /**
     * Password sign-in with Steam Guard (see [CredentialsAuthFlow]). [password] is used only by
     * this attempt and wiped when it ends, whatever the outcome. With [preferCode], a Steam
     * Guard code is asked for even when approval in the Steam app is possible.
     *
     * Only one attempt runs at a time; each has its own connection, which becomes the live one
     * on success and is closed otherwise. Browsing goes on meanwhile on the old connection.
     */
    fun signIn(username: String, password: CharArray, preferCode: Boolean) {
        // A sign-out after this point wins: the attempt neither keeps its token nor installs its session.
        val myEpoch: Int
        synchronized(lock) {
            if (_signingIn.value || authJob?.isActive == true) {
                password.fill('\u0000')
                return
            }
            _signingIn.value = true
            myEpoch = epoch
        }
        _lastError.value = null
        _notice.value = null
        addSecret(username, "account")
        step.value = SessionState.Working("Connecting to Steam", interactive = true)
        val ended = onSignInBegun()
        // Set by the body's first statement. A job cancelled before its body ran never runs the
        // finally below; the completion handler then does that cleanup (2A-L2), at most once.
        val bodyStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        authJob = scope.launch {
            bodyStarted.set(true)
            var h: SessionHandle? = null
            var installed = false
            var saved = false
            var failure: String? = "Sign-in cancelled."
            try {
                val session = try {
                    // Inside the try: if creating the session throws (the first call also builds
                    // the Steam configuration), the finally below still ends the attempt.
                    val created = factory.create()
                    h = created
                    runInterruptible { created.connect(30) }
                    created
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logError("Could not connect to Steam", e)
                    throw AuthFailure("Could not connect to Steam. Check the internet connection and try again.", cause = e)
                }
                step.value = SessionState.Working("Sending username and password", interactive = true)
                log("Auth: starting a credentials session" + if (preferCode) " (code preferred)" else "")
                val flow = session.credentialsFlow(username.trim(), password, DEVICE_NAME, preferCode, uiListener)
                authFlow = flow
                val result = runInterruptible { flow.run() }
                authFlow = null
                addSecret(result.refreshToken, "token")
                result.accessToken?.let { addSecret(it, "token") }
                addSecret(result.accountName, "account")
                log("Auth: Steam accepted the sign-in")

                step.value = SessionState.Working("Saving the login", interactive = true)
                tokens.save(SavedLogin(result.accountName, result.refreshToken))
                saved = true
                // tokens.save is not a cancellation point: a Cancel or a sign-out that came
                // meanwhile must not leave this token behind (handled in the catch below).
                val current = synchronized(lock) {
                    (epoch == myEpoch && isActive).also {
                        if (it) {
                            _hasLogin.value = true
                            loginSetAside = false
                            unknownFailures = 0
                            needsLogin.value = null
                        }
                    }
                }
                if (!current) throw CancellationException("cancelled or signed out while saving the login")
                log("Refresh token saved (AES-GCM, key in Android Keystore)")

                step.value = SessionState.Working("Signing in", interactive = true)
                val r = runInterruptible { session.logOnWithToken(result.accountName, result.refreshToken, logonTimeoutSec) }
                log("Logon result: ${r.describe}")
                if (!r.ok) {
                    closeQuietly(session)
                    failure = "The login was saved, but logging on failed (${r.describe}). Tap Retry."
                    _lastError.value = "Logging on with the new login failed (${r.describe})."
                    return@launch
                }
                val lic = runInterruptible { session.awaitLicenses(logonTimeoutSec) }
                log("Licenses: ${lic.size}")
                mutex.withLock {
                    ensureActive() // the uncontended lock is no cancellation point
                    installed = install(Live(session, user = true, licenses = lic, epoch = myEpoch, closer = ::closeLater))
                }
                if (!installed) closeQuietly(h) else failure = null
            } catch (e: CancellationException) {
                closeQuietly(h)
                log("Sign-in cancelled")
                // Also after a sign-out: a reconnect may have logged on with the token meanwhile.
                if (saved && !installed) discardLogin("the login saved by the cancelled sign-in was deleted")
            } catch (e: InterruptedException) {
                closeQuietly(h)
                log("Sign-in cancelled")
                // Also after a sign-out: a reconnect may have logged on with the token meanwhile.
                if (saved && !installed) discardLogin("the login saved by the cancelled sign-in was deleted")
            } catch (e: AuthFailure) {
                closeQuietly(h)
                logError("Sign-in failed: ${e.message}" + (e.result?.let { " ($it)" } ?: ""), e.cause ?: e)
                failure = e.message
                _lastError.value = "Sign-in failed: ${e.message}"
            } catch (e: Exception) {
                closeQuietly(h)
                logError("Sign-in failed", e)
                val msg = "Something went wrong while signing in (${e.javaClass.simpleName}). Try again; if it keeps failing, copy the log."
                failure = msg
                _lastError.value = "Sign-in failed: $msg"
            } finally {
                password.fill('\u0000')
                authFlow = null
                if (!installed) _notice.value = failure
                step.value = null
                _signingIn.value = false
            }
        }.also { j ->
            // Also when the job is cancelled before its body ran (no finally then): nothing stays held.
            j.invokeOnCompletion {
                if (bodyStarted.compareAndSet(false, true)) {
                    // The body never ran (it can not start once the job completed): end the attempt as its finally would.
                    password.fill('\u0000')
                    log("Sign-in cancelled")
                    _notice.value = "Sign-in cancelled."
                    step.value = null
                    _signingIn.value = false
                }
                ended()
            }
        }
    }

    /** Turns the sign-in's prompts into screen states. Called on the sign-in thread. */
    private val uiListener = object : AuthListener {
        override fun waitingForApproval(how: GuardKind, codeAlternative: GuardKind?) {
            step.value = SessionState.AwaitingApproval(codeAlternative?.let { codeKindOf(it) }, emailLink = how == GuardKind.EMAIL_LINK)
        }

        override fun codeNeeded(kind: GuardKind, emailHint: String?, previousRejected: Boolean) {
            step.value = SessionState.AwaitingCode(codeKindOf(kind), emailHint, previousRejected)
        }

        override fun checkingCode() {
            step.value = SessionState.Working("Checking the code", interactive = true)
        }

        // Steam drops connections that are not signed in after about a minute; the flow
        // reconnects and continues. The screen keeps showing the prompt.
        override fun reconnecting() {}

        override fun log(line: String) = this@SteamConnection.log(line)
    }

    private fun codeKindOf(k: GuardKind) = if (k == GuardKind.EMAIL_CODE) CodeKind.EMAIL else CodeKind.DEVICE

    fun submitCode(code: String) {
        if (code.isBlank()) return
        if (authFlow?.submitCode(code) == true) {
            step.value = SessionState.Working("Checking the code", interactive = true)
        }
    }

    /** While waiting for approval: show the code field instead. The same sign-in keeps running. */
    fun useCodeInstead() {
        val s = step.value
        if (s is SessionState.AwaitingApproval && s.codeKind != null) {
            log("Steam Guard: switching to a code (the same sign-in continues)")
            step.value = SessionState.AwaitingCode(s.codeKind, null, previousWrong = false)
        }
    }

    fun cancelSignIn() {
        authFlow?.cancel()
        authJob?.cancel()
    }

    /** Signs in with the saved login now (account screen Retry). */
    fun retrySavedLogin() {
        _notice.value = null
        if (loginSetAside) {
            loginSetAside = false
            unknownFailures = 0
            needsLogin.value = null
        }
        scope.launch {
            try {
                withSession(requireUser = true) { }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Sign-in with the saved login failed: ${describe(e)}")
            }
        }
    }

    /** Deletes the saved login and goes back to an anonymous connection. Downloads must be cancelled first. */
    fun signOut() {
        cancelSignIn()
        discardLogin(null)
        needsLogin.value = null
        log("Signed out; the saved login and its Keystore key were deleted")
        clearSecrets()
        _notice.value = "Signed out. The saved login was deleted."
        if (uiActive) kick()
    }

    /**
     * Deletes the saved login and retires a signed-in session; any logon begun before this
     * can't install itself any more (the epoch changes). Logs [why] when given.
     */
    private fun discardLogin(why: String?) {
        val old: Live?
        synchronized(lock) {
            epoch++
            old = live?.takeIf { it.user }
            if (old != null) live = null
        }
        tokens.delete()
        _hasLogin.value = false
        loginSetAside = false
        unknownFailures = 0
        old?.retire()
        if (old != null) _link.value = LinkState.Down
        if (why != null) {
            log("Sign-in: $why")
            if (old != null && wanted()) kick()
        }
    }

    // ---- self-tests ----------------------------------------------------------------

    /**
     * Once per process after a signed-in logon: one Workshop search, then author names for its
     * creators. Anonymous logons can't look names up (AccessDenied, Stage 1); this line in
     * the user's Copy log tells whether a signed-in session can.
     */
    private fun signedInSelfTest(l: Live) {
        if (selfTestDone) return
        selfTestDone = true
        scope.launch {
            if (!l.retain()) return@launch
            try {
                val start = System.nanoTime()
                val page = l.catalog.query(WorkshopQuery(perPage = 10))
                val ms = (System.nanoTime() - start) / 1_000_000
                val first = page.items.firstOrNull()
                log("Workshop query self-test: total ${page.total}, first: ${first?.title ?: "(no items)"}")
                log("Workshop query self-test ran signed in in $ms ms; first item ${first?.let { RecordLine.text(it) } ?: "-"}")
                val ids = page.items.map { it.creatorId }.filter { it != 0L }.distinct()
                val line = try {
                    val names = l.catalog.personaNames(ids)
                    "OK ${names.size}/${ids.size}"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SteamServiceException) {
                    "failed (${e.result}) for ${ids.size} ids"
                } catch (e: Exception) {
                    "failed (${e.javaClass.simpleName}: ${e.message}) for ${ids.size} ids"
                }
                log("Persona name self-test: $line")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError("Workshop query self-test (signed in) failed", e)
            } finally {
                l.release()
            }
        }
    }

    companion object {
        /** Distinct from the CLI's id, so both can be signed in at the same time. */
        const val LOGIN_ID = 0x57450002
        const val DEVICE_NAME = "WE Workshop Search (Android)"

        /** A drop within this time after the logon counts as a quick drop (backoff). */
        const val QUICK_DROP_MS = 30_000L

        /** A failure in a few plain words for the UI. */
        fun describe(e: Throwable): String {
            val m = e.message?.takeIf { it.isNotBlank() }
            return when {
                e is java.net.UnknownHostException -> "no internet connection"
                m != null && m.contains("timed out", ignoreCase = true) -> "no answer in time"
                m != null && m.contains("disconnected", ignoreCase = true) -> "the connection was closed"
                m != null -> m
                else -> e.javaClass.simpleName
            }
        }
    }
}
