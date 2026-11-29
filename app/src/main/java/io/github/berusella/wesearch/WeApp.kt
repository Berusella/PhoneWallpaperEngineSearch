package io.github.berusella.wesearch

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import `in`.dragonbra.javasteam.util.log.LogManager
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.log.CrashHandler
import io.github.berusella.wesearch.log.JavaSteamLogBridge
import io.github.berusella.wesearch.steam.CryptoSetup
import io.github.berusella.wesearch.steam.SteamRepository
import io.github.berusella.wesearch.steam.TokenStore

class WeApp : Application() {
    lateinit var repository: SteamRepository
        private set

    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        AppLog.i(
            "WE Search ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE}) on Android " +
                "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, " +
                "ABIs ${Build.SUPPORTED_ABIS.joinToString()}",
        )
        CrashHandler.takePending(this)?.let { AppLog.i("The previous run crashed:\n$it") }
        // Must run before any JavaSteam class is loaded (CryptoHelper picks its provider once).
        AppLog.i(CryptoSetup.install())
        LogManager.addListener(JavaSteamLogBridge)

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_WORK, "Sign-in and downloads", NotificationManager.IMPORTANCE_LOW),
        )
        repository = SteamRepository(this, TokenStore(this))
    }

    companion object {
        const val CHANNEL_WORK = "work"
    }
}
