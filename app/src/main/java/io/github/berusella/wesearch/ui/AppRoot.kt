package io.github.berusella.wesearch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.berusella.wesearch.AppGraph
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.ui.browse.BrowseActions
import io.github.berusella.wesearch.ui.browse.BrowseScreen
import io.github.berusella.wesearch.ui.browse.BrowseViewModel
import io.github.berusella.wesearch.ui.detail.DetailPlaceholder
import io.github.berusella.wesearch.ui.settings.ScreenActions
import io.github.berusella.wesearch.ui.settings.SettingsScreen
import weworkshop.steam.WorkshopItem

/** Full screens over the tabs (hand-rolled back stack; plan: no navigation library). */
sealed interface Screen {
    data class Detail(val item: WorkshopItem) : Screen
    data object Settings : Screen
}

/**
 * Tabs plus a back stack of full screens. Back: pop a screen, else go to Browse, else leave.
 * (Closing a sheet and leaving the search field come first; their own BackHandlers do that.)
 * The Browse grid's state is hoisted here, so it survives tab switches and the detail screen.
 */
@Composable
fun AppRoot(
    graph: AppGraph,
    browse: BrowseViewModel,
    settingsActions: ScreenActions,
    storageGranted: Boolean,
    onOpenSteam: (WorkshopItem) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.BROWSE) }
    val stack = remember { mutableStateListOf<Screen>() }
    val gridState = rememberLazyGridState()
    val holder = rememberSaveableStateHolder()

    BackHandler(enabled = stack.isNotEmpty() || tab != Tab.BROWSE) {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else tab = Tab.BROWSE
    }

    when (val top = stack.lastOrNull()) {
        is Screen.Detail -> DetailPlaceholder(top.item, onBack = { stack.removeAt(stack.lastIndex) }, onOpenSteam = onOpenSteam)
        Screen.Settings -> holder.SaveableStateProvider("settings") {
            SettingsRoute(graph, settingsActions, storageGranted, onBack = { stack.removeAt(stack.lastIndex) })
        }
        null -> AppShell(tab, onTab = { tab = it }) {
            holder.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.BROWSE -> BrowseRoute(browse, gridState, onOpen = { stack.add(Screen.Detail(it)) })
                    Tab.FAVORITES -> FavoritesPlaceholder()
                    Tab.DOWNLOADS -> DownloadsPlaceholder(onSettings = { stack.add(Screen.Settings) })
                }
            }
        }
    }
}

@Composable
private fun BrowseRoute(vm: BrowseViewModel, gridState: androidx.compose.foundation.lazy.grid.LazyGridState, onOpen: (WorkshopItem) -> Unit) {
    val filter by vm.filter.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val restore by vm.restoreScroll.collectAsStateWithLifecycle()
    val actions = remember(vm) {
        BrowseActions(
            onSearchChange = vm::onSearchChange,
            onSearchSubmit = vm::commitSearch,
            onClearSearch = vm::clearSearch,
            onSort = vm::onSort,
            onQuick = vm::onQuick,
            onLoadMore = vm::loadMore,
            onRetry = vm::retry,
            onRefresh = vm::refresh,
            onDefaults = vm::resetToDefaults,
            onOpen = onOpen,
            onScrolled = vm::onScrolled,
        )
    }
    // After a cold-start restore, go back to where the user was (index 0 is the count line).
    androidx.compose.runtime.LaunchedEffect(restore, results.items.size) {
        val i = restore ?: return@LaunchedEffect
        if (results.items.isNotEmpty()) {
            gridState.scrollToItem(minOf(i, results.items.lastIndex) + 1)
            vm.restoreScrollDone()
        }
    }
    // A new query starts at the top; coming back from Detail or another tab keeps the position.
    val generation by vm.queryGeneration.collectAsStateWithLifecycle()
    var seenGeneration by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(generation) }
    androidx.compose.runtime.LaunchedEffect(generation) {
        if (generation != seenGeneration) {
            seenGeneration = generation
            gridState.scrollToItem(0)
        }
    }
    BrowseScreen(filter, search, results, link, actions, gridState)
}

@Composable
private fun SettingsRoute(graph: AppGraph, actions: ScreenActions, storageGranted: Boolean, onBack: () -> Unit) {
    val conn by graph.connection.state.collectAsStateWithLifecycle()
    val session by graph.connection.account.collectAsStateWithLifecycle()
    val download by graph.download.state.collectAsStateWithLifecycle()
    val lines by AppLog.lines.collectAsStateWithLifecycle()
    val lastError by graph.connection.lastError.collectAsStateWithLifecycle()
    val signingIn by graph.connection.signingIn.collectAsStateWithLifecycle()
    val workshopRoot = remember { WorkshopPaths.rootDir(StorageAccess.downloadsDir()).path }
    SettingsScreen(
        version = io.github.berusella.wesearch.BuildConfig.VERSION_NAME,
        conn = conn,
        session = session,
        download = download,
        logLines = lines,
        lastError = lastError,
        signingIn = signingIn,
        storageGranted = storageGranted,
        workshopRoot = workshopRoot,
        actions = actions,
        onBack = onBack,
    )
}
