package io.github.berusella.wesearch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import androidx.core.content.ContextCompat
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import io.github.berusella.wesearch.data.BrowseStores
import io.github.berusella.wesearch.data.JsonStore
import io.github.berusella.wesearch.download.SingleDownload
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.service.SteamService
import io.github.berusella.wesearch.steam.CachedResults
import io.github.berusella.wesearch.steam.CatalogRepository
import io.github.berusella.wesearch.steam.ForegroundStatus
import io.github.berusella.wesearch.steam.KeystoreLoginStore
import io.github.berusella.wesearch.steam.SteamConnection
import io.github.berusella.wesearch.steam.SteamSessionHandle
import io.github.berusella.wesearch.steam.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    )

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
