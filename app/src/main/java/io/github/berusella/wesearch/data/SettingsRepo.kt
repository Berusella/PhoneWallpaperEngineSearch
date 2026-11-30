package io.github.berusella.wesearch.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The one copy of settings.json the whole app reads (Browse, Favorites, Settings, Detail). Read
 * once at start; every change is saved in order on [scope]. Without a [store] (tests) it only
 * keeps the value in memory.
 */
class SettingsRepo(
    private val store: SettingsStore?,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    /** File writes one at a time and in order. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1)

    private fun load(): AppSettings = try {
        store?.load() ?: AppSettings()
    } catch (e: Exception) {
        log("settings.json could not be loaded (${e.javaClass.simpleName}); using the defaults")
        AppSettings()
    }

    fun update(change: (AppSettings) -> AppSettings) {
        val next: AppSettings
        synchronized(this) {
            next = change(_state.value)
            if (next == _state.value) return
            _state.value = next
        }
        val s = store ?: return
        scope.launch(io) {
            try {
                s.save(_state.value)
            } catch (e: Exception) {
                log("Could not save settings.json: ${e.javaClass.simpleName}")
            }
        }
    }
}
