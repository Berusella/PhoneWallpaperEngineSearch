package io.github.berusella.wesearch.steam

import android.content.Context
import android.media.MediaScannerConnection
import android.os.PowerManager
import androidx.core.content.ContextCompat
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthenticationException
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import io.github.berusella.wesearch.download.DownloadEvent
import io.github.berusella.wesearch.download.DownloadState
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.download.reduce
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.service.SteamService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import weworkshop.steam.CryptoCheck
import weworkshop.steam.SteamSession
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.ZstdCheck
import java.io.File

/**
 * Holds the Steam session for the whole process and runs every Steam operation off the
 * main thread. The UI only reads [session], [download] and the log, and calls the
 * functions below; it never touches JavaSteam. Lives in the Application, so rotation and
 * the activity going to the background (e.g. to approve in the Steam app) don't affect it.
 * While a password sign-in or a download runs, [SteamService] keeps the process in the
 * foreground (see [foreground]).
 */
class SteamRepository(private val context: Context, private val tokens: TokenStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _session = MutableStateFlow<SessionState>(SessionState.SignedOut())
    val session: StateFlow<SessionState> = _session.asStateFlow()

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download: StateFlow<DownloadState> = _download.asStateFlow()

    /** The last failure in plain words (sign-in or download), shown above the log. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** Non-null while something must survive in the background; drives the notification. */
    val foreground: StateFlow<ForegroundStatus?> =
        combine(_session, _download) { s, d -> ForegroundStatus.from(s, d) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    @Volatile private var steam: SteamSession? = null
    @Volatile private var licenses: List<License> = emptyList()
    @Volatile private var authJob: Job? = null
    @Volatile private var authenticator: UiAuthenticator? = null
    @Volatile private var downloadJob: Job? = null
    @Volatile private var downloadCancelled = false
    @Volatile private var inDownloader = false
    private var started = false

    private fun log(msg: String) = AppLog.i(msg)

    /** Called by the activity; runs once per process. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            log("zstd self-test: ${ZstdCheck.problem() ?: "OK"}")
            log("crypto self-test: ${CryptoCheck.problem() ?: "OK"}; ${CryptoCheck.describeProvider()}")
        }
        if (tokens.exists()) {
            log("A saved login exists; signing in with it")
            signInWithSavedLogin()
        } else {
            log("No saved login; sign in with username and password")
        }
    }

    // ---- sign-in ----------------------------------------------------------------------

    fun signInWithSavedLogin() {
        if (authJob?.isActive == true) return
        authJob = scope.launch { tokenLogon() }
    }

    /** Connects and logs on with the saved refresh token. Returns the session, or null (state says why). */
    private suspend fun tokenLogon(): SteamSession? {
        val login = try {
            tokens.load()
        } catch (e: Exception) {
            AppLog.e("The saved login could not be decrypted; deleting it", e)
            tokens.delete()
            _session.value = SessionState.SignedOut("The saved login could not be read. Sign in again.")
            return null
        }
        if (login == null) {
            _session.value = SessionState.SignedOut()
            return null
        }
        AppLog.redactor.addSecret(login.refreshToken, "token")
        AppLog.redactor.addSecret(login.accountName, "account")

        val s = newSession()
        try {
            _session.value = SessionState.Working("Connecting to Steam", interactive = false)
            runInterruptible { s.connect() }
            _session.value = SessionState.Working("Signing in with the saved login", interactive = false)
            log("Logon with the saved refresh token")
            val r = runInterruptible { s.logOnWithRefreshToken(login.accountName, login.refreshToken, loginId = LOGIN_ID) }
            log("Logon result: ${r.describe}")
            if (!r.ok) {
                s.close()
                if (r.result in AuthMessages.TRANSIENT) {
                    _session.value = SessionState.Offline("Steam is not available right now (${r.describe}). Try again in a minute.")
                } else {
                    tokens.delete()
                    log("Steam rejected the saved login; it was deleted")
                    _session.value = SessionState.SignedOut("Steam rejected the saved login (${r.describe}). Sign in again.")
                }
                return null
            }
            val lic = runInterruptible { s.awaitLicenses() }
            log("Licenses: ${lic.size}")
            useSession(s, lic)
            _session.value = SessionState.SignedIn(lic.size)
            return s
        } catch (e: CancellationException) {
            s.close()
            _session.value = SessionState.Offline("Sign-in with the saved login was cancelled.")
            throw e
        } catch (e: Exception) {
            s.close()
            AppLog.e("Sign-in with the saved login failed", e)
            _session.value = SessionState.Offline("Could not sign in to Steam: ${e.javaClass.simpleName}: ${e.message}")
            return null
        }
    }

    /**
     * Password sign-in with Steam Guard. [password] is wiped when done. With [preferCode],
     * a Steam Guard code is asked for even when approval in the Steam app is possible.
     */
    fun signIn(username: String, password: CharArray, preferCode: Boolean) {
        if (authJob?.isActive == true) return
        AppLog.redactor.addSecret(username, "account")
        _session.value = SessionState.Working("Connecting to Steam", interactive = true)
        startService()
        authJob = scope.launch {
            val s = newSession()
            val auth = UiAuthenticator(preferCode, onPrompt = { _session.value = it }, log = ::log)
            authenticator = auth
            try {
                runInterruptible { s.connect() }
                _session.value = SessionState.Working("Sending username and password", interactive = true)
                log("Auth: starting a credentials session" + if (preferCode) " (code preferred)" else "")
                val result = runInterruptible {
                    s.authenticateWithCredentials(username.trim(), String(password), auth, DEVICE_NAME)
                }
                AppLog.redactor.addSecret(result.refreshToken, "token")
                AppLog.redactor.addSecret(result.accessToken, "token")
                AppLog.redactor.addSecret(result.accountName, "account")
                log("Auth: Steam accepted the sign-in")

                _session.value = SessionState.Working("Saving the login", interactive = true)
                tokens.save(SavedLogin(result.accountName, result.refreshToken))
                log("Refresh token saved (AES-GCM, key in Android Keystore)")

                _session.value = SessionState.Working("Signing in", interactive = true)
                val r = runInterruptible { s.logOnWithRefreshToken(result.accountName, result.refreshToken, loginId = LOGIN_ID) }
                log("Logon result: ${r.describe}")
                if (!r.ok) {
                    s.close()
                    _session.value = SessionState.Offline("The login was saved, but logging on failed (${r.describe}). Tap Retry.")
                    return@launch
                }
                val lic = runInterruptible { s.awaitLicenses() }
                log("Licenses: ${lic.size}")
                useSession(s, lic)
                _session.value = SessionState.SignedIn(lic.size)
            } catch (e: CancellationException) {
                s.close()
                log("Sign-in cancelled")
                _session.value = SessionState.SignedOut("Sign-in cancelled.")
            } catch (e: AuthenticationException) {
                s.close()
                log("Sign-in failed: ${e.message}")
                _session.value = SessionState.SignedOut("Sign-in failed: ${AuthMessages.describe(e.result, e.message)}")
            } catch (e: Exception) {
                s.close()
                AppLog.e("Sign-in failed", e)
                _session.value = SessionState.SignedOut("Sign-in failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                password.fill('\u0000')
                authenticator = null
            }
        }
    }

    fun submitCode(code: String) {
        if (code.isBlank()) return
        if (authenticator?.submit(code) == true) {
            _session.value = SessionState.Working("Checking the code", interactive = true)
        }
    }

    fun cancelSignIn() {
        authenticator?.cancel()
        authJob?.cancel()
    }

    fun signOut() {
        cancelSignIn()
        cancelDownload()
        steam?.close()
        steam = null
        licenses = emptyList()
        tokens.delete()
        log("Signed out; the saved login and its Keystore key were deleted")
        _session.value = SessionState.SignedOut("Signed out. The saved login was deleted.")
    }

    private fun useSession(s: SteamSession, lic: List<License>) {
        val old = steam
        steam = s
        licenses = lic
        if (old != null && old !== s) old.close()
    }

    /** The current session if still logged on, otherwise a fresh token logon. */
    private suspend fun ensureLoggedOn(): SteamSession? {
        steam?.takeIf { it.isLoggedOn }?.let { return it }
        log("The Steam connection was lost; signing in again with the saved login")
        return tokenLogon()
    }

    // ---- download ---------------------------------------------------------------------

    fun itemDir(itemId: Long): File = WorkshopPaths.itemDir(StorageAccess.downloadsDir(), itemId)

    fun startDownload(itemId: Long) {
        if (_download.value is DownloadState.Running) return
        val dir = itemDir(itemId)
        downloadCancelled = false
        inDownloader = false
        _lastError.value = null
        _download.value = DownloadState.Idle.reduce(DownloadEvent.Started(itemId, dir.path))
        startService()
        downloadJob = scope.launch {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WeSearch:download")
            wake.acquire(2 * 60 * 60 * 1000L)
            try {
                runDownload(itemId, dir)
            } catch (e: CancellationException) {
                log("Download cancelled")
                event(DownloadEvent.Finished(false, 0, 0, null, cancelled = true))
            } catch (e: Exception) {
                AppLog.e("Download failed", e)
                val reason = WorkshopDownloader.describeFailure(e)
                log("RESULT: FAILED $reason")
                _lastError.value = "Download failed: $reason"
                event(DownloadEvent.Finished(false, 0, 0, reason, cancelled = false))
            } finally {
                if (wake.isHeld) wake.release()
                inDownloader = false
            }
        }
    }

    private fun event(e: DownloadEvent) = _download.update { it.reduce(e) }

    private fun fail(reason: String) {
        log("RESULT: FAILED $reason")
        _lastError.value = "Download failed: $reason"
        event(DownloadEvent.Finished(false, 0, 0, reason, cancelled = false))
    }

    private suspend fun runDownload(itemId: Long, dir: File) {
        val app = WorkshopPaths.WALLPAPER_ENGINE_APP_ID
        log("Download of item $itemId (app $app) into $dir")
        event(DownloadEvent.Stage("Checking zstd and crypto"))
        ZstdCheck.problem()?.let { return fail(it) }
        CryptoCheck.problem()?.let { return fail(it) }
        if (!StorageAccess.granted()) return fail("All files access is not granted; allow it under Storage above")

        event(DownloadEvent.Stage("Connecting to Steam"))
        val s = ensureLoggedOn() ?: return fail("not signed in to Steam")

        event(DownloadEvent.Stage("Getting item details"))
        try {
            val info = runInterruptible { s.getWorkshopItemInfo(app, itemId) }
            if (info == null) {
                log("Item details: Steam returned no entry")
            } else {
                log(
                    "Item details: result ${info.result}, title \"${info.title}\", app ${info.consumerAppId}, " +
                        "file type ${info.fileType}, size ${WorkshopPaths.describeSize(info.fileSize)}, " +
                        "manifest ${info.manifestId}, updated ${info.timeUpdated}, banned ${info.banned}",
                )
                if (info.result != EResult.OK) return fail("Steam reports item $itemId as ${info.result}")
                if (info.consumerAppId != app) return fail("item $itemId belongs to app ${info.consumerAppId}, not Wallpaper Engine")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only diagnostics; DepotDownloader looks the item up again itself.
            AppLog.e("Item details request failed; trying the download anyway", e)
        }

        if (downloadCancelled) throw CancellationException("cancelled")
        event(DownloadEvent.Stage("Downloading"))
        inDownloader = true
        val res = runInterruptible {
            WorkshopDownloader(s, out = { line -> log("dl: $line") }, onError = { msg, e -> AppLog.e(msg, e) }).download(
                appId = app,
                pubFileId = itemId,
                outputDir = dir,
                licenses = licenses,
                isCancelled = { downloadCancelled },
                onProgress = { f -> event(DownloadEvent.Progress(f)) },
            )
        }
        inDownloader = false
        if (downloadCancelled) {
            log("RESULT: CANCELLED")
            event(DownloadEvent.Finished(false, res.files, res.bytes, null, cancelled = true))
            return
        }
        if (res.ok) {
            scanForMediaStore(dir)
            log("RESULT: OK ${res.bytes} bytes, ${res.files} files in $dir")
            event(DownloadEvent.Finished(true, res.files, res.bytes, null, cancelled = false))
        } else {
            fail(res.reason ?: "unknown error")
        }
    }

    fun cancelDownload() {
        if (_download.value !is DownloadState.Running) return
        log("Cancel requested")
        downloadCancelled = true
        event(DownloadEvent.CancelRequested)
        // WorkshopDownloader stops itself within a second via isCancelled; before that stage,
        // cancel the coroutine (this interrupts a blocking connect or logon).
        if (!inDownloader) downloadJob?.cancel()
    }

    fun cancelAll() {
        cancelSignIn()
        cancelDownload()
    }

    /** Deletes Download/WE-Workshop/<id>/ (only when no download is running). */
    fun deleteItemFolder(itemId: Long) {
        if (_download.value is DownloadState.Running) return
        val dir = itemDir(itemId)
        scope.launch {
            val ok = dir.deleteRecursively()
            log(if (ok) "Deleted $dir" else "Could not delete everything in $dir")
            _download.value = DownloadState.Idle
        }
    }

    /** Files written with plain paths are indexed by MediaStore on Android 11+, but a scan makes it immediate. */
    private fun scanForMediaStore(dir: File) {
        val files = dir.walkTopDown()
            .onEnter { !it.name.startsWith(".") || it == dir }
            .filter { it.isFile }
            .map { it.path }
            .toList()
        if (files.isNotEmpty()) MediaScannerConnection.scanFile(context, files.toTypedArray(), null, null)
    }

    private fun newSession() = SteamSession { line -> log("steam: $line") }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, android.content.Intent(context, SteamService::class.java))
        } catch (e: Exception) {
            // The work still runs; it is just less protected from being killed in the background.
            AppLog.e("Could not start the foreground service", e)
        }
    }

    companion object {
        /** Distinct from the CLI's id, so both can be signed in at the same time. */
        const val LOGIN_ID = 0x57450002
        const val DEVICE_NAME = "WE Workshop Search (Android)"
    }
}
