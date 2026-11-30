package io.github.berusella.wesearch.ui.detail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import weworkshop.steam.WorkshopItem

enum class DetailStatus { LOADING, READY, ERROR, NOT_FOUND }

/**
 * The detail screen's data (detail.js `cur`): [base] is what the list or the favorite snapshot
 * already had, shown at once; [full] arrives from Steam. [author] only when a name lookup worked.
 */
data class DetailUi(
    val id: Long,
    val base: WorkshopItem? = null,
    val full: WorkshopItem? = null,
    val status: DetailStatus = DetailStatus.LOADING,
    val error: String? = null,
    val author: String? = null,
) {
    /** The best data there is: the full item, else the instant one. */
    val item: WorkshopItem? get() = full ?: base
}

/**
 * Loads one item's full details for the screen. [fetch] returns null when Steam no longer
 * lists the item; it throws when Steam can't be asked (the instant data stays, with Retry).
 */
class DetailLoader(
    id: Long,
    base: WorkshopItem?,
    private val fetch: suspend (Long) -> WorkshopItem?,
    private val authorName: suspend (Long) -> String? = { null },
    private val onLoaded: (WorkshopItem) -> Unit = {},
    private val describe: (Throwable) -> String = { it.message ?: it.javaClass.simpleName },
) {
    private val _state = MutableStateFlow(DetailUi(id, base))
    val state: StateFlow<DetailUi> = _state.asStateFlow()

    suspend fun load() {
        val id = _state.value.id
        _state.update { it.copy(status = DetailStatus.LOADING, error = null) }
        val full = try {
            fetch(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(status = DetailStatus.ERROR, error = describe(e)) }
            return
        }
        if (full == null) {
            _state.update { it.copy(status = DetailStatus.NOT_FOUND) }
            return
        }
        _state.update { it.copy(full = full, status = DetailStatus.READY) }
        onLoaded(full)
        val name = full.creatorName ?: authorName(full.creatorId)
        if (name != null) _state.update { it.copy(author = name) }
    }
}
