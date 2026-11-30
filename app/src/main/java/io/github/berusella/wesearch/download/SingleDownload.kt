package io.github.berusella.wesearch.download

import android.content.Context
import android.media.MediaScannerConnection
import android.os.PowerManager
import `in`.dragonbra.javasteam.enums.EResult
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.steam.SteamConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import weworkshop.steam.CryptoCheck
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.ZstdCheck
import java.io.File

/**
 * The prototype's one-item download (Settings -> Account -> Developer) until the download
 * queue arrives (stage 5). Same steps as before; the connection now comes from
 * [SteamConnection.withSession] with the signed-in account.
 */
class SingleDownload(
    private val context: Context,
    private val connection: SteamConnection,
    private val scope: CoroutineScope,
    private val startService: () -> Unit,
) {
    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    @Volatile private var job: Job? = null
    @Volatile private var cancelled = false
    @Volatile private var inDownloader = false

    val isRunning: Boolean get() = _state.value is DownloadState.Running

    private fun log(msg: String) = AppLog.i(msg)

    fun itemDir(itemId: Long): File = WorkshopPaths.itemDir(StorageAccess.downloadsDir(), itemId)

    fun start(itemId: Long) {
        if (_state.value is DownloadState.Running) return
        val dir = itemDir(itemId)
        cancelled = false
        inDownloader = false
        connection.setLastError(null)
        _state.value = DownloadState.Idle.reduce(DownloadEvent.Started(itemId, dir.path))
        startService()
        job = scope.launch {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WeSearch:download")
            wake.acquire(2 * 60 * 60 * 1000L)
            try {
                run(itemId, dir)
            } catch (e: CancellationException) {
                log("Download cancelled")
                event(DownloadEvent.Finished(false, 0, 0, null, cancelled = true))
            } catch (e: Exception) {
                AppLog.e("Download failed", e)
                val reason = WorkshopDownloader.describeFailure(e)
                log("RESULT: FAILED $reason")
                connection.setLastError("Download failed: $reason")
                event(DownloadEvent.Finished(false, 0, 0, reason, cancelled = false))
            } finally {
                if (wake.isHeld) wake.release()
                inDownloader = false
            }
        }
    }

    private fun event(e: DownloadEvent) = _state.update { it.reduce(e) }

    private fun fail(reason: String) {
        log("RESULT: FAILED $reason")
        connection.setLastError("Download failed: $reason")
        event(DownloadEvent.Finished(false, 0, 0, reason, cancelled = false))
    }

    private suspend fun run(itemId: Long, dir: File) {
        val app = WorkshopPaths.WALLPAPER_ENGINE_APP_ID
        log("Download of item $itemId (app $app) into $dir")
        event(DownloadEvent.Stage("Checking zstd and crypto"))
        ZstdCheck.problem()?.let { return fail(it) }
        CryptoCheck.problem()?.let { return fail(it) }
        if (!StorageAccess.granted()) return fail("All files access is not granted; allow it under Storage above")

        event(DownloadEvent.Stage("Connecting to Steam"))
        val signedIn = try {
            connection.withSession(requireUser = true) { live -> download(itemId, dir, live) }
            true
        } catch (e: io.github.berusella.wesearch.steam.NotSignedInException) {
            false
        }
        if (!signedIn) fail("not signed in to Steam")
    }

    private suspend fun download(itemId: Long, dir: File, live: io.github.berusella.wesearch.steam.Live) {
        val app = WorkshopPaths.WALLPAPER_ENGINE_APP_ID
        val s = checkNotNull(live.handle.steam) { "no Steam session" }
        event(DownloadEvent.Stage("Getting item details"))
        try {
            val info = runInterruptible { s.getWorkshopItemInfo(app, itemId) }
            if (info == null) {
                log("Item details: Steam returned no entry")
            } else {
                log(
                    "Item details: result ${info.result}, title \"${info.title}\", app ${info.consumerAppId}, " +
                        "file type ${info.fileType}, size ${WorkshopPaths.describeSize(info.fileSize)}, " +
                        "manifest ${info.manifestId}, updated ${info.timeUpdated}, banned ${info.banned}",
                )
                if (info.result != EResult.OK) return fail("Steam reports item $itemId as ${info.result}")
                if (info.consumerAppId != app) return fail("item $itemId belongs to app ${info.consumerAppId}, not Wallpaper Engine")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only diagnostics; DepotDownloader looks the item up again itself.
            AppLog.e("Item details request failed; trying the download anyway", e)
        }

        if (cancelled) throw CancellationException("cancelled")
        event(DownloadEvent.Stage("Downloading"))
        inDownloader = true
        val res = runInterruptible {
            WorkshopDownloader(s, out = { line -> log("dl: $line") }, onError = { msg, e -> AppLog.e(msg, e) }).download(
                appId = app,
                pubFileId = itemId,
                outputDir = dir,
                licenses = live.licenses,
                isCancelled = { cancelled },
                onProgress = { f -> event(DownloadEvent.Progress(f)) },
            )
        }
        inDownloader = false
        if (cancelled) {
            log("RESULT: CANCELLED")
            event(DownloadEvent.Finished(false, res.files, res.bytes, null, cancelled = true))
            return
        }
        if (res.ok) {
            scanForMediaStore(dir)
            log("RESULT: OK ${res.bytes} bytes, ${res.files} files in $dir")
            event(DownloadEvent.Finished(true, res.files, res.bytes, null, cancelled = false))
        } else {
            fail(res.reason ?: "unknown error")
        }
    }

    fun cancel() {
        if (_state.value !is DownloadState.Running) return
        log("Cancel requested")
        cancelled = true
        event(DownloadEvent.CancelRequested)
        // WorkshopDownloader stops itself within a second via isCancelled; before that stage,
        // cancel the coroutine (this interrupts a blocking connect or logon).
        if (!inDownloader) job?.cancel()
    }

    /** Deletes Download/WE-Workshop/<id>/ (only when no download is running). */
    fun deleteItemFolder(itemId: Long) {
        if (_state.value is DownloadState.Running) return
        val dir = itemDir(itemId)
        scope.launch {
            val ok = dir.deleteRecursively()
            log(if (ok) "Deleted $dir" else "Could not delete everything in $dir")
            _state.value = DownloadState.Idle
        }
    }

    /** Files written with plain paths are indexed by MediaStore on Android 11+, but a scan makes it immediate. */
    private fun scanForMediaStore(dir: File) {
        val files = dir.walkTopDown()
            .onEnter { !it.name.startsWith(".") || it == dir }
            .filter { it.isFile }
            .map { it.path }
            .toList()
        if (files.isNotEmpty()) MediaScannerConnection.scanFile(context, files.toTypedArray(), null, null)
    }
}
