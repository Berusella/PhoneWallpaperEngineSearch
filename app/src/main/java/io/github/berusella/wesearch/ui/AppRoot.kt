package io.github.berusella.wesearch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.berusella.wesearch.AppGraph
import io.github.berusella.wesearch.download.StorageAccess
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.ui.browse.BAR_HEIGHT
import io.github.berusella.wesearch.ui.browse.BrowseActions
import io.github.berusella.wesearch.ui.browse.BrowseScreen
import io.github.berusella.wesearch.ui.browse.BrowseViewModel
import io.github.berusella.wesearch.ui.browse.HEADER_ITEMS
import io.github.berusella.wesearch.ui.browse.rememberBarAutoHide
import io.github.berusella.wesearch.ui.filters.FilterSheetActions
import io.github.berusella.wesearch.ui.filters.FilterSheetHost
import io.github.berusella.wesearch.ui.filters.FilterSheetUiState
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

/** Where a tile was on screen before a layout switch: its index and its top in pixels from the top of the grid. */
private class Anchor(val index: Int, val y: Int)

@Composable
private fun BrowseRoute(vm: BrowseViewModel, gridState: LazyGridState, onOpen: (WorkshopItem) -> Unit) {
    val filter by vm.filter.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val restore by vm.restoreScroll.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val layout = settings.browseLayout
    val bar = rememberBarAutoHide()
    val density = LocalDensity.current
    var anchor by remember { mutableStateOf<Anchor?>(null) }

    val actions = remember(vm) {
        BrowseActions(
            onSearchChange = vm::onSearchChange,
            onSearchSubmit = vm::commitSearch,
            onClearSearch = vm::clearSearch,
            onSort = vm::onSort,
            onQuick = vm::onQuick,
            onRemoveChip = vm::onRemoveChip,
            onClearAll = vm::clearAll,
            onOpenFilters = vm::openSheet,
            onLayout = { l ->
                // Keep the first tile that shows below the bar where it is (grid.js setLayout).
                // Item offsets count from the end of the content padding; viewportStartOffset is minus that padding.
                val info = gridState.layoutInfo
                val barBottom = if (bar.hidden) 0 else with(density) { BAR_HEIGHT.roundToPx() }
                val first = info.visibleItemsInfo.firstOrNull { it.offset.y - info.viewportStartOffset + it.size.height > barBottom }
                anchor = first?.let { Anchor(it.index, it.offset.y - info.viewportStartOffset) }
                vm.setLayout(l)
            },
            onLoadMore = vm::loadMore,
            onRetry = vm::retry,
            onRefresh = vm::refresh,
            onDefaults = vm::resetToDefaults,
            onOpen = onOpen,
            onScrolled = vm::onScrolled,
        )
    }
    val sheetActions = remember(vm) {
        FilterSheetActions(
            onCycle = vm::onDraftTag,
            onMatch = vm::onDraftMatch,
            onShowWebApp = vm::setShowWebApp,
            onClearAll = vm::onDraftClearAll,
            onDefaults = vm::onDraftDefaults,
            onApply = vm::applySheet,
            onClose = vm::closeSheet,
            onApplyPreset = vm::applyPreset,
            onSavePreset = vm::savePreset,
            onRenamePreset = vm::renamePreset,
            onDeletePreset = vm::deletePreset,
        )
    }
    // After a layout switch: the anchored tile back at its old place, no new query.
    LaunchedEffect(layout) {
        val a = anchor ?: return@LaunchedEffect
        anchor = null
        gridState.scrollToItem(a.index, 0)
        // scrollToItem puts the tile right under the content padding (the bar's height);
        // move it back to where it was on screen.
        val at = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == a.index }
        if (at != null && a.index > 0) gridState.scrollBy((at.offset.y - gridState.layoutInfo.viewportStartOffset - a.y).toFloat())
        bar.reset()
    }
    // After a cold-start restore, go back to where the user was (index 0 is the count line).
    LaunchedEffect(restore, results.items.size) {
        val i = restore ?: return@LaunchedEffect
        if (results.items.isNotEmpty()) {
            gridState.scrollToItem(minOf(i, results.items.lastIndex) + HEADER_ITEMS)
            vm.restoreScrollDone()
            bar.reset()
        }
    }
    // A new query starts at the top; coming back from Detail or another tab keeps the position.
    val generation by vm.queryGeneration.collectAsStateWithLifecycle()
    var seenGeneration by rememberSaveable { mutableIntStateOf(generation) }
    LaunchedEffect(generation) {
        if (generation != seenGeneration) {
            seenGeneration = generation
            gridState.scrollToItem(0)
            bar.reset()
        }
    }
    BrowseScreen(filter, search, results, link, actions, gridState, layout = layout, bar = bar)
    val sheetUi = remember { FilterSheetUiState() }
    // Each opening starts with an empty "Find a tag"; expanded groups stay as they were.
    LaunchedEffect(draft == null) { if (draft == null) sheetUi.query = "" }
    FilterSheetHost(draft, presets, settings.showWebApp, sheetActions, sheetUi)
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
