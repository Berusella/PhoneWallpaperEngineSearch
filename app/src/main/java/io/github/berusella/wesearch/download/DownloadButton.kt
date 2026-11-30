package io.github.berusella.wesearch.download

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import weworkshop.steam.WorkshopItem

/** What the detail screen's download box shows for one item. */
sealed interface DlButton {
    /** Ready to download. [blockedBy]: another item is downloading now (one at a time until the queue). */
    data class Ready(val blockedBy: Long? = null) : DlButton

    /** No saved Steam login: the button leads to Settings -> Account. */
    data object NeedsSignIn : DlButton

    /** All files access is missing: the button leads to that setting. */
    data object NeedsStorage : DlButton

    /** [percent] is null until the depot download reports progress; [stage] says what happens meanwhile. */
    data class Running(val stage: String, val percent: Int?, val cancelling: Boolean) : DlButton

    data class Done(val path: String, val bytes: Long, val files: Int) : DlButton

    data class Failed(val reason: String, val cancelled: Boolean) : DlButton
}

/** What a tap on Download (or Retry) led to. */
enum class StartResult { STARTED, NEEDS_SIGN_IN, NEEDS_STORAGE, BUSY }

/**
 * The detail screen's view of downloads. Stage 4 implements it with the one-item
 * [SingleDownload]; the download queue (stage 5) replaces [SingleDownloadButtons] with its own
 * implementation, and the screen stays as it is.
 */
interface DownloadButtonSource {
    /** The box's state for [itemId], updated as the download moves on. */
    fun button(itemId: Long): Flow<DlButton>

    /** Starts (or queues) a download of [item]; says why not when it can't. */
    fun start(item: WorkshopItem): StartResult

    fun cancel(itemId: Long)
}

/** Pure parts, unit-tested. */
object DlButtons {
    /** Download -> needs sign-in -> needs storage, unless this item has a download state of its own. */
    fun model(itemId: Long, download: DownloadState, hasLogin: Boolean, storageGranted: Boolean): DlButton {
        when (download) {
            is DownloadState.Running -> if (download.itemId == itemId) {
                val pct = download.fraction?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
                return DlButton.Running(download.stage, pct, download.cancelling)
            }
            is DownloadState.Done -> if (download.itemId == itemId) return DlButton.Done(download.dir, download.bytes, download.files)
            is DownloadState.Failed -> if (download.itemId == itemId) {
                return DlButton.Failed(download.reason, cancelled = download.reason == CANCELLED)
            }
            DownloadState.Idle -> Unit
        }
        if (!hasLogin) return DlButton.NeedsSignIn
        if (!storageGranted) return DlButton.NeedsStorage
        return DlButton.Ready(blockedBy = (download as? DownloadState.Running)?.itemId)
    }

    /** What a tap does: the same checks in the same order, then one download at a time. */
    fun startCheck(hasLogin: Boolean, storageGranted: Boolean, running: Boolean): StartResult = when {
        !hasLogin -> StartResult.NEEDS_SIGN_IN
        !storageGranted -> StartResult.NEEDS_STORAGE
        running -> StartResult.BUSY
        else -> StartResult.STARTED
    }

    /** "Downloading 45%", "Connecting to Steam…", "Cancelling…". */
    fun runningLabel(b: DlButton.Running): String = when {
        b.cancelling -> "Cancelling…"
        b.percent != null -> "Downloading ${b.percent}%"
        else -> b.stage.trimEnd('.', '…') + "…"
    }

    /** The reason SingleDownload gives a cancelled download (DownloadState.reduce). */
    const val CANCELLED = "Cancelled"
}

/** [DownloadButtonSource] over the one-item [SingleDownload] (stage 4). */
class SingleDownloadButtons(
    private val download: SingleDownload,
    private val hasLogin: StateFlow<Boolean>,
    private val storageGranted: StateFlow<Boolean>,
) : DownloadButtonSource {
    override fun button(itemId: Long): Flow<DlButton> =
        combine(download.state, hasLogin, storageGranted) { d, h, s -> DlButtons.model(itemId, d, h, s) }

    override fun start(item: WorkshopItem): StartResult {
        val r = DlButtons.startCheck(hasLogin.value, storageGranted.value, download.isRunning)
        if (r == StartResult.STARTED) download.start(item.id)
        return r
    }

    override fun cancel(itemId: Long) {
        val s = download.state.value
        if (s is DownloadState.Running && s.itemId == itemId) download.cancel()
    }
}
