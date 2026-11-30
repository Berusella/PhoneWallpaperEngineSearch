package io.github.berusella.wesearch.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.berusella.wesearch.BuildConfig
import io.github.berusella.wesearch.WeApp
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.ui.theme.WeTheme

/**
 * The only activity. It wires the repository's state into [MainScreen] and turns screen
 * actions into repository calls or Android intents; no Steam logic lives here.
 * Configuration changes (rotation, keyboard) are handled in place (see the manifest),
 * and the session lives in [WeApp], so nothing restarts.
 */
class MainActivity : ComponentActivity() {
    private val storageGranted = mutableStateOf(false)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AppLog.i("Notification permission: ${if (granted) "granted" else "denied"}")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as WeApp).repository
        repo.start()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val workshopRoot = WorkshopPaths.rootDir(StorageAccess.downloadsDir()).path
        val actions = ScreenActions(
            signIn = repo::signIn,
            submitCode = repo::submitCode,
            cancelSignIn = repo::cancelSignIn,
            useCodeInstead = repo::useCodeInstead,
            retrySavedLogin = repo::signInWithSavedLogin,
            signOut = repo::signOut,
            openSteamApp = ::openSteamApp,
            openStorageSettings = ::openStorageSettings,
            startDownload = repo::startDownload,
            cancelDownload = repo::cancelDownload,
            deleteFolder = repo::deleteItemFolder,
            copyLog = ::copyLog,
            clearLog = AppLog::clear,
        )

        setContent {
            val session by repo.session.collectAsStateWithLifecycle()
            val download by repo.download.collectAsStateWithLifecycle()
            val lines by AppLog.lines.collectAsStateWithLifecycle()
            val lastError by repo.lastError.collectAsStateWithLifecycle()
            val signingIn by repo.signingIn.collectAsStateWithLifecycle()
            WeTheme {
                MainScreen(
                    version = BuildConfig.VERSION_NAME,
                    session = session,
                    download = download,
                    logLines = lines,
                    lastError = lastError,
                    signingIn = signingIn,
                    storageGranted = storageGranted.value,
                    workshopRoot = workshopRoot,
                    actions = actions,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = StorageAccess.granted()
        if (granted != storageGranted.value || !loggedStorage) {
            AppLog.i("All files access: ${if (granted) "granted" else "not granted"}")
            loggedStorage = true
        }
        storageGranted.value = granted
    }

    private var loggedStorage = false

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
        const val MAX_CLIP_CHARS = 400_000
    }
}
