package io.github.berusella.wesearch.steam

import kotlinx.coroutines.flow.transformLatest

/**
 * Passes values on, except that a null is held back for [ms] and dropped when a non-null value
 * arrives in that time: a short gap between two pieces of work keeps the foreground service.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
fun <T : Any> kotlinx.coroutines.flow.Flow<T?>.bridgeNullGaps(ms: Long): kotlinx.coroutines.flow.Flow<T?> = transformLatest { v ->
    if (v == null) kotlinx.coroutines.delay(ms)
    emit(v)
}

/** What the Steam part of the screen shows. */
sealed interface SessionState {
    /** No usable login. [notice] explains why, e.g. after a failed sign-in. */
    data class SignedOut(val notice: String? = null) : SessionState

    /** A step is in progress. [interactive] is true for the password sign-in, which keeps a foreground service. */
    data class Working(val step: String, val interactive: Boolean) : SessionState

    /**
     * Waiting for the user to approve the sign-in in the Steam mobile app ([emailLink]: by the
     * link in Steam's email). [codeKind] is set when a code would work as well.
     */
    data class AwaitingApproval(val codeKind: CodeKind?, val emailLink: Boolean = false) : SessionState

    /** Waiting for a Steam Guard code. [emailHint] is the address hint Steam sends for email codes. */
    data class AwaitingCode(val kind: CodeKind, val emailHint: String?, val previousWrong: Boolean) : SessionState

    data class SignedIn(val licenses: Int) : SessionState

    /** A login is saved but signing in with it failed for a reason that may pass (network, Steam busy). */
    data class Offline(val message: String) : SessionState
}

enum class CodeKind { DEVICE, EMAIL }

/** The foreground notification, or null when nothing needs to stay alive. */
data class ForegroundStatus(
    val title: String,
    val text: String,
    val fraction: Float?,
    val downloads: Boolean = false,
    val conversion: Boolean = false,
) {
    /** What the notification is about, and so what its Cancel button stops (review 1, A-1). */
    enum class Kind { DOWNLOADS, SIGN_IN, CONVERSION }

    val kind: Kind get() = when {
        downloads -> Kind.DOWNLOADS
        conversion -> Kind.CONVERSION
        else -> Kind.SIGN_IN
    }

    companion object {
        /** A Scene conversion runs or waits: "Converting for the phone", "<title> · texture 3 of 6". */
        fun converting(c: io.github.berusella.wesearch.convert.ConversionsState): ForegroundStatus? {
            val r = c.running
            if (r == null) {
                val next = c.queued.firstOrNull() ?: return null
                return ForegroundStatus("Converting for the phone", "${next.title.ifBlank { "Item ${next.id}" }} · waiting", null, conversion = true)
            }
            val name = r.request.title.ifBlank { "Item ${r.request.id}" }
            return ForegroundStatus(
                "Converting for the phone", "$name · ${if (r.cancelling) "cancelling" else r.progress.text}", r.progress.fraction, conversion = true,
            )
        }

        /**
         * Downloads first ("Downloading 2 of 5", "<title> · 45%"), then an interactive sign-in.
         * Null when no job runs or waits to run and no sign-in waits for the user.
         */
        fun from(session: SessionState, queue: io.github.berusella.wesearch.download.QueueSummary): ForegroundStatus? {
            if (queue.working) {
                val j = queue.running
                val title = if (queue.total > 1) "Downloading ${minOf(queue.position, queue.total)} of ${queue.total}" else "Downloading"
                if (j == null) {
                    if (queue.waiting) return ForegroundStatus("Downloads waiting", "Waiting for a connection", null, downloads = true)
                    return ForegroundStatus(title, "Starting the next download", null, downloads = true)
                }
                val name = j.title.ifBlank { "Item ${j.id}" }
                val step = io.github.berusella.wesearch.logic.DownloadJobs.phaseText(j)
                val pct = io.github.berusella.wesearch.logic.DownloadJobs.percent(j)
                val text = if (pct != null && !j.cancelRequested) "$name · $pct%" else "$name · $step"
                return ForegroundStatus(title, text, pct?.let { it / 100f }, downloads = true)
            }
            return when (session) {
                is SessionState.Working -> if (session.interactive) ForegroundStatus("Signing in to Steam", session.step, null) else null
                is SessionState.AwaitingApproval -> ForegroundStatus(
                    "Signing in to Steam",
                    if (session.emailLink) "Open the link in Steam's email" else "Approve the sign-in in the Steam app",
                    null,
                )
                is SessionState.AwaitingCode -> ForegroundStatus("Signing in to Steam", "Enter the Steam Guard code", null)
                else -> null
            }
        }
    }
}
