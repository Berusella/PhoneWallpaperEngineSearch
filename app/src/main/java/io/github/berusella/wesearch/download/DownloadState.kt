package io.github.berusella.wesearch.download

/** What the download part of the screen shows. */
sealed interface DownloadState {
    data object Idle : DownloadState

    data class Running(
        val itemId: Long,
        val dir: String,
        val stage: String,
        /** 0..1 once the depot download reports progress, null before that. */
        val fraction: Float?,
        val cancelling: Boolean = false,
    ) : DownloadState

    data class Done(val itemId: Long, val dir: String, val files: Int, val bytes: Long) : DownloadState

    data class Failed(val itemId: Long, val dir: String, val reason: String) : DownloadState
}

sealed interface DownloadEvent {
    data class Started(val itemId: Long, val dir: String) : DownloadEvent
    data class Stage(val text: String) : DownloadEvent
    data class Progress(val fraction: Float) : DownloadEvent
    data object CancelRequested : DownloadEvent
    data class Finished(val ok: Boolean, val files: Int, val bytes: Long, val reason: String?, val cancelled: Boolean) : DownloadEvent
}

/** Pure state transitions, so they can be unit-tested without Android or Steam. */
fun DownloadState.reduce(event: DownloadEvent): DownloadState = when (event) {
    is DownloadEvent.Started -> DownloadState.Running(event.itemId, event.dir, "Starting", null)
    is DownloadEvent.Stage -> if (this is DownloadState.Running) copy(stage = event.text) else this
    // DepotDownloader reports from several threads, so updates can arrive out of order:
    // only ever move forward.
    is DownloadEvent.Progress -> if (this is DownloadState.Running) {
        val f = event.fraction.coerceIn(0f, 1f)
        copy(fraction = maxOf(fraction ?: 0f, f))
    } else this
    DownloadEvent.CancelRequested -> if (this is DownloadState.Running) copy(stage = "Cancelling", cancelling = true) else this
    is DownloadEvent.Finished -> if (this is DownloadState.Running) {
        when {
            event.cancelled -> DownloadState.Failed(itemId, dir, "Cancelled")
            event.ok -> DownloadState.Done(itemId, dir, event.files, event.bytes)
            else -> DownloadState.Failed(itemId, dir, event.reason ?: "unknown error")
        }
    } else this
}
