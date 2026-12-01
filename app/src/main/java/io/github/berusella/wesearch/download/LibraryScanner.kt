package io.github.berusella.wesearch.download

import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * Keeps [state] (the Downloaded list) in step with the download folder: rescanned off the main
 * thread when the Downloads tab opens, after each job, after a delete and on demand. Requests
 * that arrive while a scan runs collapse into one more scan.
 */
class LibraryScanner(
    private val scope: CoroutineScope,
    private val root: () -> File,
    private val jobs: () -> List<Job>,
    private val log: (String) -> Unit = {},
    /** The converter's output folder (`Download/WE-Mpkg`): converted Scenes are recognised there by name. */
    private val mpkgDir: () -> File? = { null },
) {
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    /** Ids complete on disk: the Downloaded mark on tiles, list rows and the detail screen. */
    val downloadedIds: StateFlow<Set<Long>> = state.map { it.downloadedIds }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val requests = Channel<Unit>(Channel.CONFLATED)
    private var scans = 0

    init {
        scope.launch {
            for (r in requests) {
                val s = try {
                    Library.scan(root(), jobs(), mpkgDir())
                } catch (e: Exception) {
                    LibraryState(loaded = true, problem = "Can't read the download folder (${e.javaClass.simpleName}).")
                }
                if (scans++ == 0 || s.items.size != _state.value.items.size) {
                    log("Downloaded: ${s.items.size} folder(s), ${s.downloadedIds.size} complete" + (s.problem?.let { "; $it" } ?: ""))
                }
                _state.value = s
            }
        }
    }

    fun rescanSoon() {
        requests.trySend(Unit)
    }

    /**
     * Deletes `<root>/<id>` (path-checked, refused while a job for it is active, and refused when it is
     * not [dirPath], the folder the list showed), then rescans.
     */
    fun delete(id: Long, jobState: JobState?, dirPath: String? = null): ItemFolder.DeleteResult {
        val r = ItemFolder.open(root(), id)?.delete(jobState, dirPath) ?: ItemFolder.DeleteResult.Refused("not a Workshop item folder")
        log("Delete item folder $id: ${r.javaClass.simpleName}" + ((r as? ItemFolder.DeleteResult.Refused)?.reason?.let { " ($it)" } ?: ""))
        // Gone from the list at once; the rescan confirms.
        if (r is ItemFolder.DeleteResult.Deleted || r is ItemFolder.DeleteResult.Missing) {
            _state.value = _state.value.copy(items = _state.value.items.filter { it.id != id })
        }
        rescanSoon()
        return r
    }
}
