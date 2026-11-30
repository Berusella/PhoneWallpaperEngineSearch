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
import io.github.berusella.wesearch.download.DownloadButtonSource
import io.github.berusella.wesearch.download.SingleDownloadButtons
import io.github.berusella.wesearch.download.SingleDownload
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.service.SteamService
import io.github.berusella.wesearch.steam.CachedResults
import io.github.berusella.wesearch.steam.CatalogRepository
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

    val download = SingleDownload(context, connection, scope, ::startService)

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

    /** The detail screen's Download button (the one-item download until the queue in stage 5). */
    val downloadButtons: DownloadButtonSource = SingleDownloadButtons(download, connection.hasLogin, storageGranted)

    /** filters.json, presets.json, settings.json (Browse reads them once when it starts). */
    val browseStores = BrowseStores.inDir(context.filesDir, AppLog::i)

    /** Non-null while something must survive in the background; drives the notification. */
    val foreground: StateFlow<ForegroundStatus?> =
        combine(connection.account, download.state) { s, d -> ForegroundStatus.from(s, d) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    private var started = false

    init {
        connection.workActive = { download.isRunning }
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

    fun signOut() {
        download.cancel()
        connection.signOut()
    }

    fun cancelAll() {
        connection.cancelSignIn()
        download.cancel()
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
