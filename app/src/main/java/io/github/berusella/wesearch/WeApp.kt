package io.github.berusella.wesearch

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import `in`.dragonbra.javasteam.util.log.LogManager
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.log.CrashHandler
import io.github.berusella.wesearch.log.JavaSteamLogBridge
import io.github.berusella.wesearch.steam.CryptoSetup
import io.github.berusella.wesearch.ui.images.Thumbnails

class WeApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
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
        graph = AppGraph(this)
    }

    /** Coil's process-wide loader: OkHttp, the disk cache size from Settings, memory cache, static thumbnails. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        Thumbnails.newImageLoader(context, graph.settings.state.value.imageCacheMb)

    companion object {
        const val CHANNEL_WORK = "work"

        fun graph(context: Context): AppGraph = (context.applicationContext as WeApp).graph
    }
}
