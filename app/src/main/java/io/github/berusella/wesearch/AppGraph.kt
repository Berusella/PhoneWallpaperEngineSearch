package io.github.berusella.wesearch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import androidx.core.content.ContextCompat
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import io.github.berusella.wesearch.data.BrowseStores
import io.github.berusella.wesearch.data.FavoritesStore
import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.download.DownloadQueue
import io.github.berusella.wesearch.download.LibraryScanner
import io.github.berusella.wesearch.download.QueueButtons
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.download.SteamDownloadEnv
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.logic.QueueFile
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.service.SteamService
import io.github.berusella.wesearch.steam.CachedResults
import io.github.berusella.wesearch.steam.CatalogRepository
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.ForegroundStatus
import io.github.berusella.wesearch.steam.KeystoreLoginStore
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.SteamConnection
import io.github.berusella.wesearch.steam.SteamSessionHandle
import io.github.berusella.wesearch.steam.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import weworkshop.steam.CryptoCheck
import weworkshop.steam.ZstdCheck
import java.io.File

/**
 * The process-wide singletons, created once in [WeApp] (no DI library). Lives as long as the
 * process, so rotation and the activity going to the background don't touch the connection.
 */
class AppGraph(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Shared by every SteamSession, so the CM server list (and bad-server marks) carry over. */
    private val steamConfig: SteamConfiguration by lazy { SteamConfiguration.createDefault() }

    val connection = SteamConnection(
        scope = scope,
        factory = { SteamSessionHandle({ line -> AppLog.i("steam: $line") }, steamConfig) },
        tokens = KeystoreLoginStore(TokenStore(context)),
        log = AppLog::i,
        logError = AppLog::e,
        addSecret = { v, label -> AppLog.redactor.addSecret(v, label) },
        onInteractiveWork = ::startService,
        wakeLock = ::wakeLock,
    )

    val catalog = CatalogRepository(
        source = { q, cursor -> connection.withSession(requireUser = false) { it.catalog.query(q, cursor) } },
        resultsStore = JsonStore(File(context.filesDir, "results-cache.json"), CachedResults.serializer(), AppLog::i),
        log = AppLog::i,
        detailsSource = { ids -> connection.withSession(requireUser = false) { it.catalog.details(ids) } },
        // Steam refuses author names on an anonymous logon (Stage 1), so ask only when signed in.
        namesSource = { ids ->
            val l = connection.link.value
            if (l is LinkState.Up && l.user) connection.withSession(requireUser = true) { it.catalog.personaNames(ids) } else null
        },
    )

    /** favorites.json: every heart in the app reads and changes this one list. */
    val favorites = FavoritesStore(File(context.filesDir, "favorites.json"), scope, log = AppLog::i)

    /** All files access; MainActivity updates it on every resume. */
    val storageGranted = MutableStateFlow(false)

    /**
     * `Download/WE-Workshop`. A flow so the emulator test can point the queue and the library at
     * a folder inside the app's own storage (changing it in Settings is stage 6).
     */
    val downloadRoot = MutableStateFlow<File>(WorkshopPaths.rootDir(StorageAccess.downloadsDir()))

    @Volatile private var wake: (() -> Unit)? = null

    /** jobs.json and the dispatcher; one download at a time (see DownloadQueue). */
    val queue: DownloadQueue = DownloadQueue(
        scope = scope,
        store = JsonStore(File(context.filesDir, "jobs.json"), QueueFile.serializer(), AppLog::i),
        env = SteamDownloadEnv(context, connection) { storageGranted.value },
        root = { downloadRoot.value },
        log = AppLog::i,
        onFinished = { library.rescanSoon() },
        onRunningChanged = ::holdWakeLock,
    )

    /** The Downloaded list and the Downloaded marks. */
    val library: LibraryScanner = LibraryScanner(scope, root = { downloadRoot.value }, jobs = { queue.state.value.jobs }, log = AppLog::i)

    /** The detail screen's Download box, backed by the queue. */
    val downloadButtons = QueueButtons(queue, library, connection.hasLogin, storageGranted)

    /** filters.json, presets.json, settings.json (Browse reads them once when it starts). */
    val browseStores = BrowseStores.inDir(context.filesDir, AppLog::i)

    /** Non-null while something must survive in the background; drives the notification. */
    val foreground: StateFlow<ForegroundStatus?> =
        combine(connection.account, queue.summary) { s, q -> ForegroundStatus.from(s, q) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    private var started = false

    init {
        connection.workActive = { queue.isRunning }
        scope.launch {
            queue.load()
            library.rescanSoon()
        }
        // The queue needs the foreground service while it has work (started from the app; never on boot).
        scope.launch {
            foreground.map { it != null }.distinctUntilChanged().collect { on -> if (on) startService() }
        }
        // A sign-in that worked resumes a queue paused for it.
        scope.launch {
            connection.state.map { it is ConnState.SignedIn }.distinctUntilChanged().collect { signedIn ->
                if (signedIn) queue.resume()
            }
        }
        scope.launch { storageGranted.collect { library.rescanSoon() } }
    }

    /** Called by the activity; runs once per process. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch { favorites.load() }
        scope.launch {
            AppLog.i("zstd self-test: ${ZstdCheck.problem() ?: "OK"}")
            AppLog.i("crypto self-test: ${CryptoCheck.problem() ?: "OK"}; ${CryptoCheck.describeProvider()}")
        }
        AppLog.i(if (connection.hasLogin.value) "A saved login exists; signing in with it" else "No saved login; browsing anonymously")
        watchNetwork()
    }

    /** Running downloads stop as needs_login (files kept) and the queue waits for the next sign-in. */
    fun signOut() {
        queue.onSignedOut()
        connection.signOut()
    }

    fun cancelAll() {
        connection.cancelSignIn()
        queue.cancelAll()
    }

    /** The activity started: queued jobs may run from now on. */
    fun appOpened() = queue.setAppOpened()

    /** Partial wake lock only while a job runs (the longest job's timeout is 4 h; a little more). */
    @Synchronized
    private fun holdWakeLock(running: Boolean) {
        wake?.invoke()
        wake = if (running) wakeLock("WeSearch:download", 5 * 60 * 60 * 1000L) else null
    }

    private fun watchNetwork() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = connection.onNetworkAvailable()
            })
        } catch (e: Exception) {
            AppLog.e("Could not watch the network", e)
        }
    }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, android.content.Intent(context, SteamService::class.java))
        } catch (e: Exception) {
            // The work still runs; it is just less protected from being killed in the background.
            AppLog.e("Could not start the foreground service", e)
        }
    }

    private fun wakeLock(tag: String, timeoutMs: Long): () -> Unit {
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        wake.acquire(timeoutMs)
        return { if (wake.isHeld) wake.release() }
    }
}
