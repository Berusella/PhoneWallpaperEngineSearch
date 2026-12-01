package io.github.berusella.wesearch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import io.github.berusella.wesearch.data.BrowseStores
import io.github.berusella.wesearch.data.FavoritesStore
import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.data.SettingsRepo
import io.github.berusella.wesearch.logic.Banners
import io.github.berusella.wesearch.logic.DownloadFolder
import io.github.berusella.wesearch.logic.GlobalBanner
import io.github.berusella.wesearch.logic.NetState
import io.github.berusella.wesearch.logic.Reach
import io.github.berusella.wesearch.convert.AndroidImageDecoder
import io.github.berusella.wesearch.convert.ConvertEnv
import io.github.berusella.wesearch.convert.ConvertFile
import io.github.berusella.wesearch.convert.ConversionsState
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.convert.SceneConversions
import io.github.berusella.wesearch.download.DownloadQueue
import io.github.berusella.wesearch.download.ItemFolder
import io.github.berusella.wesearch.download.LibraryScanner
import io.github.berusella.wesearch.download.QueueButtons
import io.github.berusella.wesearch.download.QueueSummary
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.download.SteamDownloadEnv
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.logic.QueueFile
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.service.AndroidKeepAlive
import io.github.berusella.wesearch.steam.CachedResults
import io.github.berusella.wesearch.steam.CatalogRepository
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.KeystoreLoginStore
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.steam.SteamConnection
import io.github.berusella.wesearch.steam.SteamSessionHandle
import io.github.berusella.wesearch.steam.TokenStore
import io.github.berusella.wesearch.work.BackgroundWork
import io.github.berusella.wesearch.work.Workers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

    /** The Android side of keeping the process alive (foreground service, wake locks); [work] drives it. */
    val keepAlive = AndroidKeepAlive(context)

    val connection = SteamConnection(
        scope = scope,
        factory = { SteamSessionHandle({ line -> AppLog.i("steam: $line") }, steamConfig) },
        tokens = KeystoreLoginStore(TokenStore(context)),
        log = AppLog::i,
        logError = AppLog::e,
        addSecret = { v, label -> AppLog.redactor.addSecret(v, label) },
        clearSecrets = { AppLog.redactor.clear() },
        onSignInBegun = { work.signInBegun() },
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

    /** filters.json, presets.json, settings.json. */
    val browseStores = BrowseStores.inDir(context.filesDir, AppLog::i)

    /** settings.json, shared by Browse, Favorites, Settings and Detail. */
    val settings = SettingsRepo(browseStores.settings, scope, AppLog::i)

    /** `Download/WE-Workshop` unless Settings chose another folder. */
    val defaultDownloadRoot: File = WorkshopPaths.rootDir(StorageAccess.downloadsDir())

    /**
     * Where new downloads go and what the Downloaded list reads. Set from settings.json at start
     * (Settings validates before saving); a flow so the emulator test can point the queue and the
     * library at a folder inside the app's own storage.
     */
    val downloadRoot = MutableStateFlow(settings.state.value.downloadDir?.let { File(it) } ?: defaultDownloadRoot)

    /**
     * Where converted Scenes go: `Download/WE-Mpkg`, next to the default download folder (the
     * Wallpaper Engine docs say the Downloads folder imports most reliably). A flow so the
     * emulator test can point it into the app's own storage.
     */
    val mpkgDir = MutableStateFlow(File(StorageAccess.downloadsDir(), MPKG_FOLDER))

    /** The phone's network and the Steam link, reduced to one offline state (see [NetState]). */
    private val _net = MutableStateFlow(NetState())
    val net: StateFlow<NetState> = _net.asStateFlow()
    @Volatile private var lostJob: Job? = null

    /** jobs.json and the dispatcher; one download at a time (see DownloadQueue). */
    val queue: DownloadQueue = DownloadQueue(
        scope = scope,
        store = JsonStore(File(context.filesDir, "jobs.json"), QueueFile.serializer(), AppLog::i),
        env = SteamDownloadEnv(context, connection) { storageGranted.value },
        root = { downloadRoot.value },
        log = AppLog::i,
        onFinished = { job ->
            library.rescanSoon()
            work.downloadFinished(job)
        },
        onRunningChanged = { running -> work.downloadsRunning(running) },
    )

    /** The Downloaded list and the Downloaded marks. */
    val library: LibraryScanner = LibraryScanner(
        scope, root = { downloadRoot.value }, jobs = { queue.state.value.jobs }, log = AppLog::i, mpkgDir = { mpkgDir.value },
    )

    /** The phone's screen, long edge in pixels (2280 on the Cat S62 Pro): what Auto quality aims at. */
    val screenLongEdgePx: Int by lazy {
        try {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            context.getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(dm)
            maxOf(dm.widthPixels, dm.heightPixels).takeIf { it > 0 } ?: 2280
        } catch (e: Exception) {
            2280
        }
    }

    /** Scene -> .mpkg conversions, one at a time (converted.json keeps the finished ones' quality and notes). */
    val conversions: SceneConversions = SceneConversions(
        scope = scope,
        store = JsonStore(File(context.filesDir, "converted.json"), ConvertFile.serializer(), AppLog::i),
        env = object : ConvertEnv {
            override fun outDir(): File = mpkgDir.value
            override fun itemDir(id: Long): File? = ItemFolder.open(downloadRoot.value, id)?.takeIf { it.exists() }?.dir
            override fun workDir(): File = File(context.cacheDir, "mpkg-work")
            override val decoder = AndroidImageDecoder()
            override fun screenLongEdge(): Int = screenLongEdgePx
            override fun mediaScan(file: File) {
                android.media.MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
            }
        },
        log = AppLog::i,
        onChanged = { library.rescanSoon() },
        onRunningChanged = { on -> work.conversionRunning(on) },
    )

    /** The detail screen's Download box, backed by the queue. */
    val downloadButtons = QueueButtons(queue, library, connection.hasLogin, storageGranted)

    /** An item to open in Detail (the emulator test's way in; AppRoot consumes it). */
    val openItemRequest = MutableStateFlow<Long?>(null)

    /** The app-wide banner above the tabs: offline, Steam unreachable, or the saved login expired. */
    val banner: StateFlow<GlobalBanner?> =
        combine(net, connection.state) { n, c ->
            Banners.global(n.reach, tokenRejected = c is ConnState.NeedsLogin, signingIn = c is ConnState.SigningIn)
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Sign-in, downloads and conversions as one: the notification, the foreground service, wake
     * locks, the notification's Cancel, Android's time limit and the download-to-conversion hand-off.
     */
    val work: BackgroundWork = BackgroundWork(
        scope = scope,
        keepAlive = keepAlive,
        workers = object : Workers {
            override val signIn: Flow<SessionState> get() = connection.account
            override val downloads: Flow<QueueSummary> get() = queue.summary
            override val conversions: Flow<ConversionsState> get() = this@AppGraph.conversions.state
            override fun cancelSignIn() = connection.cancelSignIn()
            override fun cancelDownloads() = queue.cancelAll()
            override fun suspendDownloads() = queue.suspendAll()
            override fun cancelConversions() = this@AppGraph.conversions.cancelAll()
            override fun convert(req: ConvertRequest) {
                this@AppGraph.conversions.start(req)
            }
        },
        settings = { settings.state.value },
        downloadRoot = { downloadRoot.value },
        log = AppLog::i,
        logError = AppLog::e,
    )

    private var started = false

    init {
        // Jobs that wait for the connection keep the reconnect loop going too.
        connection.workActive = { queue.hasPendingWork }
        scope.launch {
            queue.load()
            conversions.load()
            library.rescanSoon()
        }
        // A sign-in that worked resumes a queue paused for it.
        scope.launch {
            connection.state.map { it is ConnState.SignedIn }.distinctUntilChanged().collect { signedIn ->
                if (signedIn) queue.resume()
            }
        }
        scope.launch { storageGranted.collect { library.rescanSoon() } }
        // The Steam link feeds the offline state; a link that is up again lets waiting jobs start.
        scope.launch {
            connection.link.collect { l ->
                val e = when (l) {
                    is LinkState.Up -> NetState.Event.SteamUp
                    is LinkState.Offline -> NetState.Event.SteamFailed(l.reason)
                    else -> NetState.Event.SteamOther
                }
                _net.update { it.reduce(e) }
                if (l is LinkState.Up) queue.onSteamReachable()
            }
        }
        scope.launch {
            net.map { it.reach }.distinctUntilChanged().collect { r -> AppLog.i("Reachability: ${r.name.lowercase().replace('_', ' ')}") }
        }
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

    /** The activity started: queued jobs may run from now on. */
    fun appOpened() = queue.setAppOpened()

    /**
     * Android's default network: available at once; lost only after [NETWORK_LOST_DELAY_MS]
     * without any network (a Wi-Fi to mobile handover reports a loss and a new network in quick
     * succession, which must not stop a download).
     */
    private fun watchNetwork() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        if (!hasNetworkNow(cm)) setNetwork(false, immediate = true)
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = setNetwork(true)
                override fun onLost(network: Network) = setNetwork(false)
            })
        } catch (e: Exception) {
            AppLog.e("Could not watch the network", e)
        }
    }

    private fun hasNetworkNow(cm: ConnectivityManager): Boolean {
        val n = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /**
     * The network came or went (also the instrumented test's hook when it can't switch the
     * emulator's network). Lost: confirmed after a short delay, then Browse shows the offline
     * banner and the queue stops and waits. Back: the queue and the Steam connection go on at once.
     */
    @Synchronized
    fun setNetwork(available: Boolean, immediate: Boolean = false) {
        lostJob?.cancel()
        lostJob = null
        if (available) {
            _net.update { it.reduce(NetState.Event.NetworkAvailable) }
            queue.setNetwork(true)
            connection.onNetworkAvailable()
            return
        }
        lostJob = scope.launch {
            if (!immediate) delay(NETWORK_LOST_DELAY_MS)
            val cm = context.getSystemService(ConnectivityManager::class.java)
            if (!immediate && cm != null && hasNetworkNow(cm)) return@launch
            AppLog.i("No network")
            _net.update { it.reduce(NetState.Event.NetworkLost) }
            queue.setNetwork(false)
        }
    }

    /** The banner's Retry: connect now instead of waiting for the next backoff step. */
    fun retryNow() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm != null && hasNetworkNow(cm)) setNetwork(true)
        connection.retryNow()
    }

    // ---- settings -----------------------------------------------------------------------

    /** Shared storage (`/storage/emulated/0`): download folders must lie inside it. */
    @Suppress("DEPRECATION")
    fun sharedStorageRoot(): File = Environment.getExternalStorageDirectory()

    private fun appPrivateDirs(): List<File> =
        listOfNotNull(context.filesDir, context.cacheDir, context.getExternalFilesDir(null)?.parentFile, context.externalCacheDir?.parentFile)

    /** Checks a folder typed in Settings with the download folder rules; nothing is saved. */
    fun checkDownloadFolder(path: String): DownloadFolder.Result =
        DownloadFolder.check(path, sharedStorageRoot(), appPrivateDirs(), create = true)

    /**
     * Saves [path] as the download folder after [checkDownloadFolder] passed. Existing files stay
     * where they are; a running download finishes in the old folder, later ones use the new one.
     */
    fun setDownloadFolder(path: String): DownloadFolder.Result {
        val r = checkDownloadFolder(path)
        if (r is DownloadFolder.Result.Ok) {
            val dir = r.dir
            val default = dir.path == defaultDownloadRoot.path
            settings.update { it.copy(downloadDir = if (default) null else dir.path) }
            downloadRoot.value = dir
            AppLog.i("Download folder: ${if (default) "the default" else "changed"}")
            library.rescanSoon()
        }
        return r
    }

    fun resetDownloadFolder() {
        settings.update { it.copy(downloadDir = null) }
        downloadRoot.value = defaultDownloadRoot
        AppLog.i("Download folder: reset to the default")
        library.rescanSoon()
    }

    companion object {
        const val NETWORK_LOST_DELAY_MS = 2_000L
        const val MPKG_FOLDER = "WE-Mpkg"
    }
}
