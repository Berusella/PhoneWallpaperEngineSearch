package io.github.berusella.wesearch.download

import android.content.Context
import android.media.MediaScannerConnection
import android.os.StatFs
import `in`.dragonbra.javasteam.enums.EResult
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.logic.Phase
import io.github.berusella.wesearch.steam.Live
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.steam.SteamConnection
import kotlinx.coroutines.runInterruptible
import weworkshop.steam.CryptoCheck
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.ZstdCheck
import java.io.File
import java.io.IOException

/**
 * [DownloadEnv] on the real app: the process's [SteamConnection] (slot 0 only, see
 * [DownloadQueue]), All files access, StatFs and the media scanner.
 */
class SteamDownloadEnv(
    private val context: Context,
    private val connection: SteamConnection,
    private val storageGranted: () -> Boolean,
) : DownloadEnv {
    override fun hasLogin(): Boolean = connection.hasLogin.value

    override fun sessionPhase(): Phase = when (val l = connection.link.value) {
        is LinkState.Up -> if (l.user) Phase.READING_ITEM else Phase.SIGNING_IN
        else -> Phase.CONNECTING
    }

    override fun selfCheck(): String? = ZstdCheck.problem() ?: CryptoCheck.problem()

    override fun storageProblem(root: File): String? {
        val appOwn = context.getExternalFilesDir(null)?.let { root.absolutePath.startsWith(it.absolutePath) } == true
        if (!appOwn && !storageGranted()) {
            return "All files access is off. Allow it (Downloads tab or Settings), then retry."
        }
        // check_download_dir: create only the last component, then really write (access() can lie on FUSE).
        if (!root.isDirectory) {
            val parent = root.parentFile
            if (parent == null || !parent.isDirectory) return "The folder ${parent?.path} does not exist."
            if (!root.mkdir() && !root.isDirectory) return "Can't create ${root.path}."
        }
        return try {
            val probe = File.createTempFile(".we-write-test.", "", root)
            probe.delete()
            null
        } catch (e: IOException) {
            "Can't write to ${root.path}. Allow All files access, then retry."
        }
    }

    override fun freeBytes(root: File): Long? = try {
        StatFs(root.path).availableBytes
    } catch (e: Exception) {
        null
    }

    override suspend fun <T> withSession(slot: Int, block: suspend (DlSession) -> T): T {
        require(slot == 0) { "one download at a time (slot $slot)" }
        return connection.withSession(requireUser = true) { live -> block(Session(live)) }
    }

    override fun mediaScan(files: List<File>) {
        if (files.isNotEmpty()) MediaScannerConnection.scanFile(context, files.map { it.path }.toTypedArray(), null, null)
    }

    private class Session(private val live: Live) : DlSession {
        private val steam = checkNotNull(live.handle.steam) { "no Steam session" }

        override val loginId: Int = SteamConnection.LOGIN_ID
        override val alive: Boolean get() = live.handle.isLoggedOn

        override suspend fun itemInfo(id: Long): ItemInfo? {
            val app = WorkshopPaths.WALLPAPER_ENGINE_APP_ID
            val info = runInterruptible { steam.getWorkshopItemInfo(app, id) } ?: return null
            AppLog.i(
                "Item details: result ${info.result}, app ${info.consumerAppId}, file type ${info.fileType}, " +
                    "size ${WorkshopPaths.describeSize(info.fileSize)}, manifest ${info.manifestId}, banned ${info.banned}",
            )
            val status = when (info.result) {
                EResult.OK -> ItemInfo.Status.OK
                EResult.FileNotFound, EResult.Invalid -> ItemInfo.Status.NOT_FOUND
                EResult.AccessDenied, EResult.Banned -> ItemInfo.Status.NO_ACCESS
                else -> ItemInfo.Status.OTHER
            }
            return ItemInfo(status, info.title.ifBlank { null }, info.consumerAppId, info.fileSize.takeIf { it > 0 }, info.result.toString())
        }

        override suspend fun download(
            id: Long,
            dir: File,
            stallSec: Long,
            isCancelled: () -> Boolean,
            onProgress: (Float) -> Unit,
            log: (String) -> Unit,
        ): DlResult {
            val r = runInterruptible {
                WorkshopDownloader(
                    steam,
                    out = { line ->
                        AppLog.i("dl $id: $line")
                        log(AppLog.redactor.redact(line))
                    },
                    onError = { msg, e -> AppLog.e("dl $id: $msg", e) },
                ).download(
                    appId = WorkshopPaths.WALLPAPER_ENGINE_APP_ID,
                    pubFileId = id,
                    outputDir = dir,
                    licenses = live.licenses,
                    stallTimeoutSec = stallSec,
                    isCancelled = isCancelled,
                    onProgress = onProgress,
                )
            }
            AppLog.i("dl $id: RESULT ${if (r.ok) "OK ${r.bytes} bytes, ${r.files} files" else "FAILED ${r.reason}"}")
            return DlResult(r.ok, r.files, r.bytes, r.reason)
        }
    }
}
