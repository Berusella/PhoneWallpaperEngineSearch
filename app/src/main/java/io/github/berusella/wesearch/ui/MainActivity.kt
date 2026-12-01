package io.github.berusella.wesearch.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.berusella.wesearch.BuildConfig
import io.github.berusella.wesearch.WeApp
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.ui.browse.BrowseViewModel
import io.github.berusella.wesearch.ui.settings.ScreenActions
import io.github.berusella.wesearch.ui.theme.WeTheme
import io.github.berusella.wesearch.logic.DetailText
import java.time.LocalDate

/**
 * The only activity. It wires the app graph's state into [AppRoot] and turns screen actions
 * into graph calls or Android intents; no Steam logic lives here. Configuration changes
 * (rotation, keyboard) are handled in place (see the manifest), and the connection lives in
 * the process ([io.github.berusella.wesearch.AppGraph]), so nothing restarts.
 */
class MainActivity : ComponentActivity() {
    private val storageGranted = mutableStateOf(false)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AppLog.i("Notification permission: ${if (granted) "granted" else "denied"}")
        }

    /** Favorites export: the user picks where the file goes (Storage Access Framework). */
    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) WeApp.graph(this).favorites.exportTo { contentResolver.openOutputStream(uri, "wt") }
        }

    /** Favorites import: a file from this app or the web app's export. */
    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) WeApp.graph(this).favorites.importFrom { contentResolver.openInputStream(uri) }
        }

    private val browse: BrowseViewModel by viewModels {
        viewModelFactory {
            initializer {
                val graph = WeApp.graph(this@MainActivity)
                BrowseViewModel(graph.catalog, graph.connection.link, graph.browseStores, log = AppLog::i, settingsRepo = graph.settings)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = WeApp.graph(this)
        graph.start()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val conn = graph.connection
        val settingsActions = ScreenActions(
            signIn = conn::signIn,
            submitCode = conn::submitCode,
            cancelSignIn = conn::cancelSignIn,
            useCodeInstead = conn::useCodeInstead,
            retrySavedLogin = conn::retrySavedLogin,
            signOut = graph::signOut,
            openSteamApp = ::openSteamApp,
            openStorageSettings = ::openStorageSettings,
            copyLog = ::copyLog,
            clearLog = AppLog::clear,
            openRepo = { view(io.github.berusella.wesearch.ui.settings.REPO_URL, "No app can open the link") },
        )

        val platform = PlatformActions(
            openUrl = ::openUrl,
            openSteamPage = ::openOnSteam,
            copyText = ::copyText,
            openStorageSettings = ::openStorageSettings,
            exportFavorites = {
                graph.favorites.clearMessage()
                launchSafely { exportLauncher.launch("we-favorites-${LocalDate.now()}.json") }
            },
            importFavorites = {
                graph.favorites.clearMessage()
                launchSafely { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            },
            openInWallpaperEngine = ::openInWallpaperEngine,
        )

        setContent {
            WeTheme {
                AppRoot(
                    graph = graph,
                    browse = browse,
                    settingsActions = settingsActions,
                    storageGranted = storageGranted.value,
                    platform = platform,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val graph = WeApp.graph(this)
        graph.connection.setUiActive(true)
        // Queued downloads (also ones interrupted when Android killed the process) run from here on.
        graph.appOpened()
        // A start Android refused while the app was in the background is tried again now (A-5).
        graph.work.appStarted()
    }

    override fun onStop() {
        super.onStop()
        browse.saveNow()
        WeApp.graph(this).connection.setUiActive(false)
    }

    override fun onResume() {
        super.onResume()
        val granted = StorageAccess.granted()
        if (granted != storageGranted.value || !loggedStorage) {
            AppLog.i("All files access: ${if (granted) "granted" else "not granted"}")
            loggedStorage = true
        }
        storageGranted.value = granted
        WeApp.graph(this).storageGranted.value = granted
    }

    private var loggedStorage = false

    /** The item's Steam page: built from the numeric id and checked before it goes to another app. */
    private fun openOnSteam(id: Long) {
        val url = DetailText.steamPageUrl(id)
        if (!DetailText.isSteamPageUrl(url)) return
        view(url!!, "No app can open the Steam page")
    }

    /** A link from a description or a preview: plain http(s) only, nothing else leaves the app. */
    private fun openUrl(url: String) {
        if (!DetailText.isWebUrl(url)) {
            AppLog.i("Refused to open a link that is not http(s)")
            return
        }
        view(url, "No app can open this link")
    }

    private fun view(url: String, missing: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast(missing)
        }
    }

    /**
     * Offers a converted .mpkg to the Wallpaper Engine app: ACTION_VIEW on a read-only content URI
     * from our FileProvider, limited to that app's package. Whether the app takes a file this way
     * is not documented; when no activity of it resolves, the caller shows the manual way
     * (Import File in Wallpaper Engine). Returns true when an activity was started.
     */
    private fun openInWallpaperEngine(file: java.io.File): Boolean {
        val uri = try {
            androidx.core.content.FileProvider.getUriForFile(this, "$packageName.mpkg", file)
        } catch (e: IllegalArgumentException) {
            AppLog.i("Open in Wallpaper Engine: the file is outside the shared folder")
            return false
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, MPKG_MIME)
            .setPackage(WALLPAPER_ENGINE_PACKAGE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = packageManager.resolveActivity(intent, 0)
        if (resolved == null) {
            val installed = packageManager.getLaunchIntentForPackage(WALLPAPER_ENGINE_PACKAGE) != null
            AppLog.i("Open in Wallpaper Engine: " + if (installed) "the app takes no file this way; showing Import File" else "the app is not installed")
            return false
        }
        return try {
            startActivity(intent)
            AppLog.i("Open in Wallpaper Engine: handed the file to ${resolved.activityInfo?.name ?: "the app"}")
            true
        } catch (e: Exception) {
            AppLog.i("Open in Wallpaper Engine failed (${e.javaClass.simpleName}); showing Import File")
            false
        }
    }

    private fun copyText(label: String, text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun launchSafely(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            toast("No app on this phone can pick a file")
        }
    }

    private fun openStorageSettings() {
        AppLog.i("Opening the All files access setting")
        for (intent in StorageAccess.settingsIntents(this)) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // try the next one
            }
        }
        toast("Could not open the setting. Go to Settings > Apps > WE Search > Permissions.")
    }

    private fun openSteamApp() {
        val intent = packageManager.getLaunchIntentForPackage(STEAM_PACKAGE)
        if (intent == null) {
            AppLog.i("Steam app not found on this phone")
            toast("The Steam app is not installed")
            return
        }
        startActivity(intent)
    }

    private fun copyLog() {
        val header = "WE Search ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
        // Very long clips can exceed the binder limit; keep the newest part.
        val text = (header + "\n" + AppLog.text()).takeLast(MAX_CLIP_CHARS)
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("WE Search log", text))
        toast("Log copied (${AppLog.lines.value.size} lines)")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val STEAM_PACKAGE = "com.valvesoftware.android.steam.community"
        const val WALLPAPER_ENGINE_PACKAGE = "io.wallpaperengine.weclient"
        const val MPKG_MIME = "application/octet-stream"
        const val MAX_CLIP_CHARS = 400_000
    }
}
