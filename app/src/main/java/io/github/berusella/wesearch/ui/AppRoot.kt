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
import io.github.berusella.wesearch.download.ItemFolder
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
import io.github.berusella.wesearch.ui.settings.SettingsActions
import io.github.berusella.wesearch.ui.settings.SettingsUi
import io.github.berusella.wesearch.ui.signin.SignInActions
import io.github.berusella.wesearch.ui.signin.SignInForm
import io.github.berusella.wesearch.ui.signin.SignInScreen
import io.github.berusella.wesearch.ui.components.AppBanner
import io.github.berusella.wesearch.ui.images.Thumbnails
import io.github.berusella.wesearch.logic.BannerTab
import io.github.berusella.wesearch.logic.Banners
import io.github.berusella.wesearch.logic.DownloadFolder
import io.github.berusella.wesearch.logic.GlobalBanner
import io.github.berusella.wesearch.logic.Reach
import io.github.berusella.wesearch.ui.detail.DetailStatus
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.SessionState
import androidx.compose.ui.platform.LocalContext
import weworkshop.steam.WorkshopItem
import io.github.berusella.wesearch.convert.ConvertRequest
import io.github.berusella.wesearch.convert.ConvertStart
import io.github.berusella.wesearch.convert.PhoneState
import io.github.berusella.wesearch.convert.PhoneStates
import io.github.berusella.wesearch.ui.convert.ConvertActions
import io.github.berusella.wesearch.ui.convert.DeleteConvertedDialog
import io.github.berusella.wesearch.ui.convert.QualitySheetHost
import io.github.berusella.wesearch.ui.convert.QualitySheetUi
import io.github.berusella.wesearch.ui.convert.rememberQualitySheetState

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
    /**
     * Hands a converted .mpkg to the Wallpaper Engine app (a content URI, ACTION_VIEW). False when
     * no activity of that app takes it; the screen then says how to import it by hand.
     */
    val openInWallpaperEngine: (java.io.File) -> Boolean = { false },
)

/** Full screens over the tabs (hand-rolled back stack; plan: no navigation library). */
sealed interface Screen {
    /** [base]: what the list or the favorite snapshot already knows, shown at once. */
    data class Detail(val id: Long, val base: WorkshopItem?) : Screen
    data object Settings : Screen

    /** Sign in to Steam (from Settings, Downloads, a Download button or the "Sign in again" banner). */
    data object SignIn : Screen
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
    val banner by graph.banner.collectAsStateWithLifecycle()
    val favIds = remember(favs) { favs.mapTo(HashSet()) { it.itemId } }
    val sheet = rememberQualitySheetState()
    val settingsNow by graph.settings.state.collectAsStateWithLifecycle()
    var deleteConverted by remember { mutableStateOf<Pair<Long, String>?>(null) }

    fun keyOf(i: Int, s: Screen): String = when (s) {
        is Screen.Detail -> "detail-$i-${s.id}"
        Screen.Settings -> "settings"
        Screen.SignIn -> "signin"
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
        if (stack.lastOrNull() != Screen.SignIn) stack.add(Screen.SignIn)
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

    /** "Convert for phone": the quality sheet, pre-selected from Settings; it reads the scene meanwhile. */
    fun openConvert(id: Long, title: String) {
        sheet.open(id, title.ifBlank { "Item $id" }, settingsNow.quality)
    }

    fun openConverted(c: PhoneState.Converted) {
        if (!platform.openInWallpaperEngine(java.io.File(c.path))) {
            toast.show("In Wallpaper Engine, tap Import File and choose Download/${io.github.berusella.wesearch.AppGraph.MPKG_FOLDER}/${c.fileName}")
        }
    }

    fun convertActions(id: Long, title: String, converted: String?) = ConvertActions(
        onConvert = { openConvert(id, title) },
        onCancel = { graph.conversions.cancel(id) },
        onOpen = { openConverted(it) },
        onDelete = { if (converted != null) deleteConverted = id to converted },
    )

    fun deleteConvertedNow(id: Long) {
        deleteScope.launch {
            val ok = withContext(Dispatchers.IO) { graph.conversions.deleteOutput(id) }
            toast.show(if (ok) "Converted file deleted" else "Not deleted: the file is in use or can't be removed.")
        }
    }

    fun showDownloads(section: DownloadsSection) {
        while (stack.isNotEmpty()) pop()
        dlSection = section
        tab = Tab.DOWNLOADS
    }

    val openRequest by graph.openItemRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openRequest) {
        val id = openRequest ?: return@LaunchedEffect
        graph.openItemRequest.value = null
        openItem(id, null)
    }

    val sheetTarget = sheet.target
    LaunchedEffect(sheetTarget) {
        val (id, _) = sheetTarget ?: return@LaunchedEffect
        val r = withContext(Dispatchers.IO) { graph.conversions.plan(id) }
        if (sheet.target?.first != id) return@LaunchedEffect
        r.onSuccess { sheet.plan = it }.onFailure { sheet.problem = it.message ?: "The scene can't be read." }
    }

    BackHandler(enabled = stack.isNotEmpty() || tab != Tab.BROWSE) {
        if (stack.isNotEmpty()) pop() else tab = Tab.BROWSE
    }

    Box(Modifier.fillMaxSize()) {
        when (val top = stack.lastOrNull()) {
            is Screen.Detail -> holder.SaveableStateProvider(keyOf(stack.lastIndex, top)) {
                DetailRoute(top, graph, favorite = top.id in favIds, convert = { title, converted -> convertActions(top.id, title, converted) }) { retry ->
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
                SettingsRoute(graph, settingsActions, storageGranted, onBack = { pop() }, onSignIn = { openSignIn() }, toast = toast)
            }
            Screen.SignIn -> holder.SaveableStateProvider("signin") {
                SignInRoute(graph, settingsActions, onBack = { pop() })
            }
            null -> {
                AppShell(
                    tab, onTab = { tab = it }, downloadsBadge = activeJobs, banner = banner,
                    onBannerAction = { b ->
                        if (b == GlobalBanner.SIGN_IN_AGAIN) {
                            openSignIn()
                        } else {
                            graph.retryNow()
                            browse.retry()
                        }
                    },
                ) {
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
                                onLayout = browse::setFavoritesLayout,
                                onExport = platform.exportFavorites,
                                onImport = platform.importFavorites,
                            ),
                        )
                        Tab.DOWNLOADS -> DownloadsRoute(
                            graph, storageGranted, dlSection, onSection = { dlSection = it }, banner,
                            DownloadsActions(
                                onSettings = { stack.add(Screen.Settings) },
                                onSignIn = { openSignIn() },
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
                                onConvert = { e -> openConvert(e.id, e.title) },
                                onCancelConvert = { graph.conversions.cancel(it) },
                                onOpenConverted = { openConverted(it) },
                                onDeleteConverted = { e -> deleteConvertedNow(e.id) },
                            ),
                        )
                    }
                }
                }
            }
        }
        val target = sheet.target
        QualitySheetHost(
            target?.let { (_, title) -> QualitySheetUi(title, sheet.plan, sheet.problem, sheet.selected, graph.screenLongEdgePx) },
            onSelect = { sheet.selected = it },
            onConvert = { q ->
                val t = sheet.target
                sheet.close()
                if (t != null) {
                    val r = graph.conversions.start(ConvertRequest(t.first, t.second, q))
                    toast.show(if (r == ConvertStart.ALREADY) "Already converting" else "Converting for the phone")
                }
            },
            onClose = { sheet.close() },
        )
        deleteConverted?.let { (id, path) ->
            DeleteConvertedDialog(path, onDismiss = { deleteConverted = null }, onConfirm = {
                deleteConverted = null
                deleteConvertedNow(id)
            })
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
private fun DetailRoute(
    screen: Screen.Detail,
    graph: AppGraph,
    favorite: Boolean,
    convert: (title: String, convertedPath: String?) -> ConvertActions,
    actions: (retry: () -> Unit) -> DetailActions,
) {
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
    val lib by graph.library.state.collectAsStateWithLifecycle()
    val conv by graph.conversions.state.collectAsStateWithLifecycle()
    val entry = lib.entry(screen.id)
    val phone = PhoneStates.of(entry, conv)
    val convertedPath = entry?.converted?.path
    val base = remember(screen, actions) { actions { attempt++ } }
    val title = ui.item?.title?.ifBlank { null } ?: entry?.title.orEmpty()
    val a = remember(base, title, convertedPath) {
        DetailActions(
            onBack = base.onBack, onFavorite = base.onFavorite, onOpenSteam = base.onOpenSteam, onOpenUrl = base.onOpenUrl,
            onTag = base.onTag, onOpenItem = base.onOpenItem, onRetry = base.onRetry, onRemoveFavorite = base.onRemoveFavorite,
            onDownload = base.onDownload, onCancelDownload = base.onCancelDownload, onCopyPath = base.onCopyPath,
            onSignIn = base.onSignIn, onAllowStorage = base.onAllowStorage, onShowDownloads = base.onShowDownloads,
            convert = convert(title, convertedPath),
        )
    }
    val net by graph.net.collectAsStateWithLifecycle()
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val offline = net.reach != Reach.ONLINE
    // Back online with the details still missing: load them without a tap.
    LaunchedEffect(offline) { if (!offline && ui.full == null && ui.status == DetailStatus.ERROR) attempt++ }
    DetailScreen(ui, favorite, button, a, offline = offline, animatePreviews = settings.animatePreviews, phone = phone)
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
    FavoritesScreen(items, settings.favLayout, message, actions, gridState, isDownloaded = { it in downloaded })
}

@Composable
private fun DownloadsRoute(
    graph: AppGraph,
    storageGranted: Boolean,
    section: DownloadsSection,
    onSection: (DownloadsSection) -> Unit,
    banner: GlobalBanner?,
    actions: DownloadsActions,
) {
    val q by graph.queue.state.collectAsStateWithLifecycle()
    val summary by graph.queue.summary.collectAsStateWithLifecycle()
    val lib by graph.library.state.collectAsStateWithLifecycle()
    val root by graph.downloadRoot.collectAsStateWithLifecycle()
    val conv by graph.conversions.state.collectAsStateWithLifecycle()
    // Each visit reads the folder again (other apps and the web tool change it too).
    LaunchedEffect(Unit) { graph.library.rescanSoon() }
    DownloadsScreen(
        DownloadsUi(
            jobs = q.jobs, paused = q.paused, library = lib, storageGranted = storageGranted, folder = root.path,
            waiting = summary.waiting, pausedBanner = Banners.downloadsPaused(q.paused, banner), conversions = conv,
        ),
        section, onSection, actions,
    )
}

private suspend fun deleteFolder(graph: AppGraph, e: io.github.berusella.wesearch.download.LibraryEntry, toast: ToastState) {
    val state = graph.queue.jobs.value.firstOrNull { it.id == e.id }?.state
    val r = withContext(Dispatchers.IO) { graph.library.delete(e.id, state, e.dirPath) }
    when (r) {
        is ItemFolder.DeleteResult.Deleted, ItemFolder.DeleteResult.Missing -> {
            graph.queue.forget(e.id)
            toast.show("Deleted")
        }
        is ItemFolder.DeleteResult.Refused -> toast.show("Not deleted: ${r.reason}.")
        is ItemFolder.DeleteResult.Failed -> toast.show(r.reason)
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
            onContinue = vm::continueLoading,
            onClearSizeLimit = vm::clearSizeLimit,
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
            onMaxSize = vm::onDraftMaxSize,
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
private fun SettingsRoute(
    graph: AppGraph,
    actions: ScreenActions,
    storageGranted: Boolean,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    toast: ToastState,
) {
    val conn by graph.connection.state.collectAsStateWithLifecycle()
    val session by graph.connection.account.collectAsStateWithLifecycle()
    val lines by AppLog.lines.collectAsStateWithLifecycle()
    val lastError by graph.connection.lastError.collectAsStateWithLifecycle()
    val signingIn by graph.connection.signingIn.collectAsStateWithLifecycle()
    val jobs by graph.queue.jobs.collectAsStateWithLifecycle()
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val root by graph.downloadRoot.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var cacheVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(cacheVersion) { cacheBytes = Thumbnails.diskCacheSize(context) }
    val ui = SettingsUi(
        versionName = io.github.berusella.wesearch.BuildConfig.VERSION_NAME,
        versionCode = io.github.berusella.wesearch.BuildConfig.VERSION_CODE,
        conn = conn,
        session = session,
        signingIn = signingIn,
        activeDownloads = DownloadJobs.activeCount(jobs),
        storageGranted = storageGranted,
        folder = root.path,
        defaultFolder = graph.defaultDownloadRoot.path,
        settings = settings,
        imageCacheBytes = cacheBytes,
        logLines = lines,
        lastError = lastError,
        mpkgFolder = graph.mpkgDir.value.path,
    )
    val a = remember(actions) {
        SettingsActions(
            onBack = onBack,
            openSignIn = onSignIn,
            signOut = actions.signOut,
            retrySavedLogin = actions.retrySavedLogin,
            openStorageSettings = actions.openStorageSettings,
            setFolder = { text ->
                when (val r = graph.setDownloadFolder(text)) {
                    is DownloadFolder.Result.Ok -> {
                        toast.show("Download folder saved")
                        null
                    }
                    is DownloadFolder.Result.Problem -> r.message
                }
            },
            resetFolder = {
                graph.resetDownloadFolder()
                toast.show("Download folder reset to the default")
            },
            setImageCacheMb = { mb -> graph.settings.update { it.copy(imageCacheMb = mb) } },
            clearImageCache = {
                scope.launch {
                    Thumbnails.clearCaches(context)
                    cacheVersion++
                    toast.show("Image cache cleared")
                }
            },
            setAnimatePreviews = { on -> graph.settings.update { it.copy(animatePreviews = on) } },
            setConvertAfterDownload = { on ->
                graph.settings.update { it.copy(convertAfterDownload = on) }
                AppLog.i("Convert scenes after download: ${if (on) "on" else "off"}")
            },
            setConvertQuality = { q ->
                graph.settings.update { it.copy(convertQuality = q.wire) }
                AppLog.i("Scene conversion size: ${q.label}")
            },
            copyLog = actions.copyLog,
            clearLog = actions.clearLog,
            openRepo = actions.openRepo,
        )
    }
    SettingsScreen(ui, a)
}

/** The sign-in screen; it closes by itself once Steam accepted the sign-in. */
@Composable
private fun SignInRoute(graph: AppGraph, actions: ScreenActions, onBack: () -> Unit) {
    val session by graph.connection.account.collectAsStateWithLifecycle()
    val signingIn by graph.connection.signingIn.collectAsStateWithLifecycle()
    val conn by graph.connection.state.collectAsStateWithLifecycle()
    val form = remember { SignInForm() }
    // Any end of an attempt (signed in, refused, cancelled, failed) clears the typed password.
    LaunchedEffect(signingIn) { form.onSigningIn(signingIn) }
    // Signed in during this visit: clear the password and go back to where the user came from.
    var startedSignedIn by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(session is SessionState.SignedIn) {
        val signedIn = session is SessionState.SignedIn
        if (startedSignedIn == null) startedSignedIn = signedIn
        if (signedIn) {
            form.password = ""
            if (startedSignedIn == false) onBack()
        }
    }
    val a = remember(actions) {
        SignInActions(
            signIn = actions.signIn,
            submitCode = actions.submitCode,
            cancel = actions.cancelSignIn,
            useCodeInstead = actions.useCodeInstead,
            openSteamApp = actions.openSteamApp,
            retrySavedLogin = actions.retrySavedLogin,
            signOut = actions.signOut,
            onBack = onBack,
        )
    }
    SignInScreen(session, signingIn, a, form, expiredReason = (conn as? ConnState.NeedsLogin)?.reason)
}
