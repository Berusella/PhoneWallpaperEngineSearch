package io.github.berusella.wesearch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import android.os.PowerManager
import androidx.core.content.ContextCompat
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
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.convert.SceneConversions
import io.github.berusella.wesearch.download.DownloadQueue
import io.github.berusella.wesearch.download.Library
import io.github.berusella.wesearch.logic.Job as QueueJob
import io.github.berusella.wesearch.logic.JobState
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
import io.github.berusella.wesearch.steam.bridgeNullGaps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    val connection = SteamConnection(
        scope = scope,
        factory = { SteamSessionHandle({ line -> AppLog.i("steam: $line") }, steamConfig) },
        tokens = KeystoreLoginStore(TokenStore(context)),
        log = AppLog::i,
        logError = AppLog::e,
        addSecret = { v, label -> AppLog.redactor.addSecret(v, label) },
        clearSecrets = { AppLog.redactor.clear() },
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

    @Volatile private var wake: (() -> Unit)? = null

    /** Guards [wake] and [convertWake] only; nothing is called while it is held except PowerManager. */
    private val wakeGuard = Any()

    /** jobs.json and the dispatcher; one download at a time (see DownloadQueue). */
    val queue: DownloadQueue = DownloadQueue(
        scope = scope,
        store = JsonStore(File(context.filesDir, "jobs.json"), QueueFile.serializer(), AppLog::i),
        env = SteamDownloadEnv(context, connection) { storageGranted.value },
        root = { downloadRoot.value },
        log = AppLog::i,
        onFinished = ::afterDownload,
        onRunningChanged = ::holdWakeLock,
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

    @Volatile private var convertWake: (() -> Unit)? = null

    /** Scene -> .mpkg conversions, one at a time (converted.json keeps the finished ones' quality and notes). */
    val conversions: SceneConversions = SceneConversions(
        scope = scope,
        store = JsonStore(File(context.filesDir, "converted.json"), ConvertFile.serializer(), AppLog::i),
        env = object : ConvertEnv {
            override fun outDir(): File = mpkgDir.value
            override fun itemDir(id: Long): File? = Library.resolveItemDir(downloadRoot.value, id.toString())?.takeIf { it.isDirectory }
            override fun workDir(): File = File(context.cacheDir, "mpkg-work")
            override val decoder = AndroidImageDecoder()
            override fun screenLongEdge(): Int = screenLongEdgePx
            override fun mediaScan(file: File) {
                android.media.MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
            }
        },
        log = AppLog::i,
        onChanged = { library.rescanSoon() },
        onRunningChanged = { on ->
            synchronized(wakeGuard) {
                convertWake?.invoke()
                convertWake = if (on) wakeLock("WeSearch:convert", 60 * 60 * 1000L) else null
            }
        },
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
     * Non-null while something must survive in the background; drives the notification. A null
     * shorter than [FOREGROUND_GAP_MS] is bridged: between the last download and its automatic
     * conversion, or a sign-in and the queue resuming, the service must not stop, because Android
     * 12+ refuses to start it again from the background (review 1, B-M2 / A-5).
     */
    val foreground: StateFlow<ForegroundStatus?> =
        combine(connection.account, queue.summary, conversions.state) { s, q, c -> ForegroundStatus.from(s, q) ?: ForegroundStatus.converting(c) }
            .bridgeNullGaps(FOREGROUND_GAP_MS)
            .stateIn(scope, SharingStarted.Eagerly, null)

    private var started = false

    init {
        // Jobs that wait for the connection keep the reconnect loop going too.
        connection.workActive = { queue.hasPendingWork }
        scope.launch {
            queue.load()
            conversions.load()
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

    /** The notification's Cancel: stops only what the notification showed (review 1, A-1). */
    fun cancelFromNotification(kind: ForegroundStatus.Kind) {
        when (kind) {
            ForegroundStatus.Kind.DOWNLOADS -> queue.cancelAll()
            ForegroundStatus.Kind.SIGN_IN -> connection.cancelSignIn()
            ForegroundStatus.Kind.CONVERSION -> conversions.cancelAll()
        }
    }

    /** The activity started: (re)starts the foreground service while work exists, e.g. after Android refused a start from the background (A-5). */
    fun ensureService() {
        if (foreground.value != null) startService()
    }

    /**
     * A download ended: the library rescans, and a Scene that finished is converted for the phone
     * when Settings has "Convert scenes after download" on (the default).
     */
    private fun afterDownload(j: QueueJob) {
        library.rescanSoon()
        val s = settings.state.value
        if (j.state != JobState.DONE || !s.convertAfterDownload) return
        try {
            val dir = Library.resolveItemDir(downloadRoot.value, j.id.toString()) ?: return
            val info = Library.inspect(dir)
            if (info.type != "scene") return
            conversions.start(ConvertRequest(j.id, j.title.ifBlank { info.projectTitle.orEmpty() }, s.quality, auto = true))
        } catch (e: Exception) {
            AppLog.e("Could not start the conversion after download", e)
        }
    }

    /** The activity started: queued jobs may run from now on. */
    fun appOpened() = queue.setAppOpened()

    /**
     * Partial wake lock only while a job runs, taken again for each job (the longest job's timeout
     * is 4 h; a little more). The queue calls this while holding its own lock, so it takes only
     * [wakeGuard], never this object's monitor, which [setNetwork] holds while it calls into the
     * queue (review 1, B-L1: that order was a deadlock).
     */
    private fun holdWakeLock(running: Boolean) {
        synchronized(wakeGuard) {
            wake?.invoke()
            wake = if (running) wakeLock("WeSearch:download", 5 * 60 * 60 * 1000L) else null
        }
    }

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
        const val FOREGROUND_GAP_MS = 3_000L
        const val MPKG_FOLDER = "WE-Mpkg"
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
