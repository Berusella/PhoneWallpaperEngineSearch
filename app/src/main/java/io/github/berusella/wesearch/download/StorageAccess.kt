package io.github.berusella.wesearch.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import java.io.File

/**
 * "All files access" (MANAGE_EXTERNAL_STORAGE). The downloader writes with plain file paths
 * (okio), creates a hidden .DepotDownloader/ folder and must be able to overwrite and delete
 * files that Termux or an earlier install of this app created in the same folder. Scoped
 * storage without this permission only shows an app its own files, and forgets ownership on
 * uninstall, so retries and deletes across reinstalls would fail.
 */
object StorageAccess {
    fun granted(): Boolean = Environment.isExternalStorageManager()

    @Suppress("DEPRECATION") // still the real path; with All files access plain File I/O works there
    fun downloadsDir(): File = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    /** The app's own page in Settings > All files access, or the list if that page is missing. */
    fun settingsIntents(context: Context): List<Intent> = listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    )
}
