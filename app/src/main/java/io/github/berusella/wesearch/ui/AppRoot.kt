package io.github.berusella.wesearch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import io.github.berusella.wesearch.download.DlButton
import io.github.berusella.wesearch.download.Library
import io.github.berusella.wesearch.download.QueueButtons
import io.github.berusella.wesearch.download.StartResult
import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.JobSnapshot
import io.github.berusella.wesearch.ui.downloads.DownloadsActions
import io.github.berusella.wesearch.ui.downloads.DownloadsScreen
import io.github.berusella.wesearch.ui.downloads.DownloadsSection
import io.github.berusella.wesearch.ui.downloads.DownloadsText
import io.github.berusella.wesearch.ui.downloads.DownloadsUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import io.github.berusella.wesearch.logic.ActiveChips
import io.github.berusella.wesearch.logic.DetailText
import io.github.berusella.wesearch.logic.FavSnapshot
import io.github.berusella.wesearch.logic.Favorites
import io.github.berusella.wesearch.steam.SteamConnection
import io.github.berusella.wesearch.ui.components.ToastHost
import io.github.berusella.wesearch.ui.components.ToastState
import io.github.berusella.wesearch.ui.detail.DetailActions
import io.github.berusella.wesearch.ui.detail.DetailLoader
import io.github.berusella.wesearch.ui.detail.DetailScreen
import io.github.berusella.wesearch.ui.favorites.FavoritesActions
import io.github.berusella.wesearch.ui.favorites.FavoritesScreen
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.settings.ScreenActions
import io.github.berusella.wesearch.ui.settings.SettingsScreen
import weworkshop.steam.WorkshopItem

/** What the activity does for the screens: links, the clipboard, system settings, files. */
class PlatformActions(
    /** An http(s) link from a description or a preview; checked again before it leaves the app. */
    val openUrl: (String) -> Unit = {},
    /** The item's Steam page, built from its id. */
    val openSteamPage: (Long) -> Unit = {},
    val copyText: (label: String, text: String) -> Unit = { _, _ -> },
    val openStorageSettings: () -> Unit = {},
    /** Storage Access Framework: CreateDocument / OpenDocument for the favorites file. */
    val exportFavorites: () -> Unit = {},
    val importFavorites: () -> Unit = {},
)

/** Full screens over the tabs (hand-rolled back stack; plan: no navigation library). */
sealed interface Screen {
    /** [base]: what the list or the favorite snapshot already knows, shown at once. */
    data class Detail(val id: Long, val base: WorkshopItem?) : Screen
    data object Settings : Screen
}

/**
 * Tabs plus a back stack of full screens. Back: pop a screen, else go to Browse, else leave.
 * (Closing a sheet and leaving the search field come first; their own BackHandlers do that.)
 * The Browse and Favorites grids' states are hoisted here, so they survive tab switches and
 * the detail screen; each detail screen keeps its scroll position under a child detail.
 */
@Composable
fun AppRoot(
    graph: AppGraph,
    browse: BrowseViewModel,
    settingsActions: ScreenActions,
    storageGranted: Boolean,
    platform: PlatformActions,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.BROWSE) }
    var dlSection by rememberSaveable { mutableStateOf(DownloadsSection.QUEUE) }
    val downloaded by graph.library.downloadedIds.collectAsStateWithLifecycle()
    val jobs by graph.queue.jobs.collectAsStateWithLifecycle()
    val activeJobs = remember(jobs) { DownloadJobs.activeCount(jobs) }
    val stack = remember { mutableStateListOf<Screen>() }
    val gridState = rememberLazyGridState()
    val favGrid = rememberLazyGridState()
    val holder = rememberSaveableStateHolder()
    val toast = remember { ToastState() }
    val deleteScope = rememberCoroutineScope()
    val favs by graph.favorites.list.collectAsStateWithLifecycle()
    val favIds = remember(favs) { favs.mapTo(HashSet()) { it.itemId } }

    fun keyOf(i: Int, s: Screen): String = when (s) {
        is Screen.Detail -> "detail-$i-${s.id}"
        Screen.Settings -> "settings"
    }

    fun pop() {
        val i = stack.lastIndex
        if (i < 0) return
        holder.removeState(keyOf(i, stack[i]))
        stack.removeAt(i)
    }

    fun openItem(id: Long, base: WorkshopItem?, fallback: WorkshopItem? = null) {
        val b = base
            ?: browse.results.value.items.firstOrNull { it.id == id }
            ?: graph.favorites.get(id)?.let { Favorites.toItem(it) }
            ?: fallback
        stack.add(Screen.Detail(id, b))
    }

    fun removeFavorite(id: Long) {
        val snap = graph.favorites.remove(id) ?: return
        toast.show("Removed from favorites", "Undo") { graph.favorites.restore(snap) }
    }

    fun toggleFavorite(item: WorkshopItem) {
        if (graph.favorites.isFavorite(item.id)) {
            removeFavorite(item.id)
        } else if (graph.favorites.add(item)) {
            toast.show("Added to favorites")
        }
    }

    fun openSignIn() {
        stack.add(Screen.Settings)
        toast.show("Sign in under Account to download. Browsing works without an account.")
    }

    fun filterByTag(name: String) {
        val key = DetailText.tagKeyFor(name) ?: return
        val label = ActiveChips.tagLabel(key)
        val before = browse.includeTag(key)
        if (before == null) {
            toast.show("Browse already includes \u201C$label\u201D")
            return
        }
        while (stack.isNotEmpty()) pop()
        tab = Tab.BROWSE
        toast.show("Browse filtered by \u201C$label\u201D", "Undo") { browse.restoreFilter(before) }
    }

    fun showStart(r: StartResult) {
        when (r) {
            StartResult.NEEDS_SIGN_IN -> openSignIn()
            StartResult.NEEDS_STORAGE -> platform.openStorageSettings()
            else -> QueueButtons.toast(r)?.let { msg ->
                if (r == StartResult.QUEUED_PAUSED) toast.show(msg, "Sign in") { openSignIn() } else toast.show(msg)
            }
        }
    }

    fun download(item: WorkshopItem) = showStart(graph.downloadButtons.start(item))

    fun showDownloads(section: DownloadsSection) {
        while (stack.isNotEmpty()) pop()
        dlSection = section
        tab = Tab.DOWNLOADS
    }

    BackHandler(enabled = stack.isNotEmpty() || tab != Tab.BROWSE) {
        if (stack.isNotEmpty()) pop() else tab = Tab.BROWSE
    }

    Box(Modifier.fillMaxSize()) {
        when (val top = stack.lastOrNull()) {
            is Screen.Detail -> holder.SaveableStateProvider(keyOf(stack.lastIndex, top)) {
                DetailRoute(top, graph, favorite = top.id in favIds) { retry ->
                    DetailActions(
                        onBack = { pop() },
                        onFavorite = { toggleFavorite(it) },
                        onOpenSteam = platform.openSteamPage,
                        onOpenUrl = platform.openUrl,
                        onTag = { filterByTag(it) },
                        onOpenItem = { openItem(it, null) },
                        onRetry = retry,
                        onRemoveFavorite = { id ->
                            removeFavorite(id)
                            pop()
                        },
                        onDownload = { download(it) },
                        onCancelDownload = { graph.downloadButtons.cancel(it) },
                        onCopyPath = { path ->
                            platform.copyText("Workshop folder", path)
                            toast.show("Path copied")
                        },
                        onSignIn = { openSignIn() },
                        onAllowStorage = platform.openStorageSettings,
                        onShowDownloads = { showDownloads(DownloadsSection.DOWNLOADED) },
                    )
                }
            }
            Screen.Settings -> holder.SaveableStateProvider("settings") {
                SettingsRoute(graph, settingsActions, storageGranted, onBack = { pop() })
            }
            null -> AppShell(tab, onTab = { tab = it }, downloadsBadge = activeJobs) {
                holder.SaveableStateProvider(tab.name) {
                    when (tab) {
                        Tab.BROWSE -> BrowseRoute(
                            browse, gridState, favIds, downloaded,
                            onOpen = { openItem(it.id, it) },
                            onFavorite = { toggleFavorite(it) },
                        )
                        Tab.FAVORITES -> FavoritesRoute(
                            graph, browse, favs, favGrid, downloaded,
                            FavoritesActions(
                                onOpen = { openItem(it.id, it) },
                                onRemove = { removeFavorite(it.id) },
                                onLayout = browse::setLayout,
                                onExport = platform.exportFavorites,
                                onImport = platform.importFavorites,
                            ),
                        )
                        Tab.DOWNLOADS -> DownloadsRoute(
                            graph, storageGranted, dlSection, onSection = { dlSection = it },
                            DownloadsActions(
                                onSettings = { stack.add(Screen.Settings) },
                                onSignIn = { stack.add(Screen.Settings) },
                                onAllowStorage = platform.openStorageSettings,
                                onAdd = { id -> showStart(graph.downloadButtons.enqueue(JobSnapshot(id))) },
                                onCancel = { graph.queue.cancel(it) },
                                onRetry = { id ->
                                    when (graph.queue.retry(id)) {
                                        is DownloadJobs.RetryResult.NeedsSignIn -> openSignIn()
                                        else -> Unit
                                    }
                                },
                                onRemove = { graph.queue.remove(it) },
                                onClearFinished = { graph.queue.clearFinished() },
                                onOpenJob = { j -> openItem(j.id, null, DownloadsText.itemOf(j)) },
                                onOpenEntry = { e -> openItem(e.id, null, DownloadsText.itemOf(e)) },
                                onResume = { e ->
                                    val j = graph.queue.jobs.value.firstOrNull { it.id == e.id }
                                    showStart(graph.downloadButtons.enqueue(DownloadsText.snapshotOf(e, j)))
                                },
                                onDelete = { e -> deleteScope.launch { deleteFolder(graph, e, toast) } },
                                onCopyPath = { path ->
                                    platform.copyText("Workshop path", path)
                                    toast.show("Path copied")
                                },
                                onRescan = { graph.library.rescanSoon() },
                            ),
                        )
                    }
                }
            }
        }
        ToastHost(
            toast,
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = if (stack.isEmpty()) WeSpacing.navHeight else 0.dp),
        )
    }
}

@Composable
private fun DetailRoute(screen: Screen.Detail, graph: AppGraph, favorite: Boolean, actions: (retry: () -> Unit) -> DetailActions) {
    val loader = remember(screen) {
        DetailLoader(
            id = screen.id,
            base = screen.base,
            fetch = { graph.catalog.details(it) },
            authorName = { graph.catalog.authorName(it) },
            onLoaded = { graph.favorites.refresh(it) },
            describe = { e -> SteamConnection.describe(e).replaceFirstChar { it.uppercase() }.let { if (it.endsWith('.')) it else "$it." } },
        )
    }
    var attempt by remember(screen) { mutableIntStateOf(0) }
    LaunchedEffect(loader, attempt) { loader.load() }
    val ui by loader.state.collectAsStateWithLifecycle()
    val button by remember(screen.id) { graph.downloadButtons.button(screen.id) }.collectAsStateWithLifecycle(DlButton.Ready)
    val a = remember(screen, actions) { actions { attempt++ } }
    DetailScreen(ui, favorite, button, a)
}

@Composable
private fun FavoritesRoute(
    graph: AppGraph,
    browse: BrowseViewModel,
    favs: List<FavSnapshot>,
    gridState: LazyGridState,
    downloaded: Set<Long>,
    actions: FavoritesActions,
) {
    val settings by browse.settings.collectAsStateWithLifecycle()
    val message by graph.favorites.message.collectAsStateWithLifecycle()
    val items = remember(favs) { favs.map { Favorites.toItem(it) } }
    FavoritesScreen(items, settings.browseLayout, message, actions, gridState, isDownloaded = { it in downloaded })
}

@Composable
private fun DownloadsRoute(
    graph: AppGraph,
    storageGranted: Boolean,
    section: DownloadsSection,
    onSection: (DownloadsSection) -> Unit,
    actions: DownloadsActions,
) {
    val q by graph.queue.state.collectAsStateWithLifecycle()
    val lib by graph.library.state.collectAsStateWithLifecycle()
    val root by graph.downloadRoot.collectAsStateWithLifecycle()
    // Each visit reads the folder again (other apps and the web tool change it too).
    LaunchedEffect(Unit) { graph.library.rescanSoon() }
    DownloadsScreen(
        DownloadsUi(jobs = q.jobs, paused = q.paused, library = lib, storageGranted = storageGranted, folder = root.path),
        section, onSection, actions,
    )
}

private suspend fun deleteFolder(graph: AppGraph, e: io.github.berusella.wesearch.download.LibraryEntry, toast: ToastState) {
    val state = graph.queue.jobs.value.firstOrNull { it.id == e.id }?.state
    val r = withContext(Dispatchers.IO) { graph.library.delete(e.id, state) }
    when (r) {
        is Library.DeleteResult.Deleted, Library.DeleteResult.Missing -> {
            graph.queue.forget(e.id)
            toast.show("Deleted")
        }
        is Library.DeleteResult.Refused -> toast.show("Not deleted: ${r.reason}.")
        is Library.DeleteResult.Failed -> toast.show(r.reason)
    }
}

/** Where a tile was on screen before a layout switch: its index and its top in pixels from the top of the grid. */
private class Anchor(val index: Int, val y: Int)

@Composable
private fun BrowseRoute(
    vm: BrowseViewModel,
    gridState: LazyGridState,
    favorites: Set<Long>,
    downloaded: Set<Long>,
    onOpen: (WorkshopItem) -> Unit,
    onFavorite: (WorkshopItem) -> Unit,
) {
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
            onOpen = { onOpen(it) },
            onScrolled = vm::onScrolled,
            onFavorite = { onFavorite(it) },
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
    BrowseScreen(filter, search, results, link, actions, gridState, layout = layout, bar = bar, isDownloaded = { it in downloaded }, favorites = favorites)
    val sheetUi = remember { FilterSheetUiState() }
    // Each opening starts with an empty "Find a tag"; expanded groups stay as they were.
    LaunchedEffect(draft == null) { if (draft == null) sheetUi.query = "" }
    FilterSheetHost(draft, presets, settings.showWebApp, sheetActions, sheetUi)
}

@Composable
private fun SettingsRoute(graph: AppGraph, actions: ScreenActions, storageGranted: Boolean, onBack: () -> Unit) {
    val conn by graph.connection.state.collectAsStateWithLifecycle()
    val session by graph.connection.account.collectAsStateWithLifecycle()
    val lines by AppLog.lines.collectAsStateWithLifecycle()
    val lastError by graph.connection.lastError.collectAsStateWithLifecycle()
    val signingIn by graph.connection.signingIn.collectAsStateWithLifecycle()
    val workshopRoot = remember { WorkshopPaths.rootDir(StorageAccess.downloadsDir()).path }
    SettingsScreen(
        version = io.github.berusella.wesearch.BuildConfig.VERSION_NAME,
        conn = conn,
        session = session,
        logLines = lines,
        lastError = lastError,
        signingIn = signingIn,
        storageGranted = storageGranted,
        workshopRoot = workshopRoot,
        actions = actions,
        onBack = onBack,
    )
}
