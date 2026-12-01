package io.github.berusella.wesearch.ui.browse

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.ActiveChips
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.SizeFilter
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.components.WorkshopListRow
import io.github.berusella.wesearch.ui.components.WorkshopTile
import io.github.berusella.wesearch.ui.images.Thumb
import io.github.berusella.wesearch.ui.images.Thumbnails
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import kotlinx.coroutines.flow.distinctUntilChanged
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem

/** Everything Browse can ask for; [BrowseRoute] wires it to the view model. */
class BrowseActions(
    val onSearchChange: (String) -> Unit = {},
    val onSearchSubmit: () -> Unit = {},
    val onClearSearch: () -> Unit = {},
    val onSort: (String) -> Unit = {},
    val onQuick: (QuickToggles.Quick) -> Unit = {},
    val onRemoveChip: (ActiveChips.Chip) -> Unit = {},
    val onClearAll: () -> Unit = {},
    val onOpenFilters: () -> Unit = {},
    val onLayout: (BrowseLayout) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    /** "Load more" after a load stopped at the size limit's cap. */
    val onContinue: () -> Unit = {},
    val onClearSizeLimit: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onDefaults: () -> Unit = {},
    val onOpen: (WorkshopItem) -> Unit = {},
    val onScrolled: (Int) -> Unit = {},
    /** The heart on a tile; null hides the hearts. */
    val onFavorite: ((WorkshopItem) -> Unit)? = null,
)

/** Grid items before the first tile (the result count line). */
const val HEADER_ITEMS = 1

/** Ask for the next page when fewer than this many items are left below the viewport (plan: 9). */
private const val PREFETCH_ITEMS = 9

const val BROWSE_GRID_TAG = "browse-grid"
const val BROWSE_TILE_TAG = "browse-tile"
const val BROWSE_COUNT_TAG = "browse-count"
const val KEEP_LOOKING_TAG = "keep-looking"

/**
 * The Browse screen: the bar (search, layout, Filters; sort, Mobile, Portrait, chips) over
 * the results in the chosen layout. The bar floats over the list and slides away on scroll
 * down (a transform; nothing below it moves), back on scroll up; it stays at the top of the
 * list, while the list is too short to scroll, while the search field has focus, and when
 * there are no results. Stateless apart from that: everything comes in as values, so the
 * screenshot tests drive it with fake data.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    filter: FilterState,
    search: String,
    results: BrowseResults,
    link: LinkState,
    actions: BrowseActions,
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    layout: BrowseLayout = BrowseLayout.G3,
    bar: BarAutoHide = rememberBarAutoHide(),
    isDownloaded: (Long) -> Boolean = { false },
    favorites: Set<Long> = emptySet(),
) {
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    var searchFocused by remember { mutableStateOf(false) }
    val focusedNow by rememberUpdatedState(searchFocused)
    val items = results.items
    // The offline banner is app-wide since stage 6 (AppShell), above this screen.
    val top: Dp = BAR_HEIGHT
    val barPx = with(density) { BAR_HEIGHT.toPx() }

    // Where the bar must stay: near the top (within its own height) or a list too short to scroll.
    val pinned by remember(gridState) {
        derivedStateOf {
            (gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset < barPx) ||
                (!gridState.canScrollForward && !gridState.canScrollBackward)
        }
    }
    val keep = pinned || searchFocused || items.isEmpty()
    LaunchedEffect(keep) { if (keep) bar.reset() }
    val shift by animateFloatAsState(if (bar.hidden && !keep) 1f else 0f, tween(200), label = "bar")

    // Only finger scrolls (drags and their flings) arrive here; the app's own jumps don't.
    val connection = remember(bar, focus) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // A scroll outside the bar lets go of the search field, so focus never pins the bar.
                if (focusedNow && available.y != 0f) focus.clearFocus()
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                bar.onScroll(-consumed.y)
                return Offset.Zero
            }
        }
    }

    val error = results.error
    Box(modifier.fillMaxSize().background(WeColors.bg).clipToBounds().nestedScroll(connection)) {
        when {
            items.isNotEmpty() -> {
                val ptr = rememberPullToRefreshState()
                val refreshing = results.refreshing && !results.restored
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = actions.onRefresh,
                    state = ptr,
                    modifier = Modifier.fillMaxSize(),
                    indicator = { FlatIndicator(ptr, refreshing, Modifier.align(Alignment.TopCenter).padding(top = top)) },
                ) {
                    ResultsGrid(results, link, actions, gridState, layout, top, isDownloaded, favorites)
                }
            }
            error != null -> Box(Modifier.padding(top = top)) { FirstLoadError(error, link, actions.onRetry) }
            results.paused -> Box(Modifier.padding(top = top)) { NothingSmallYet(results, actions) }
            results.loading || results.hasMore -> Box(Modifier.padding(top = top)) { FirstLoad(link, layout) }
            else -> Box(Modifier.padding(top = top)) { EmptyResults(filter, results, actions) }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = -shift * size.height },
        ) {
            BrowseBar(filter, search, layout, actions, onSearchFocus = { searchFocused = it })
        }
    }
}

/** Pull-to-refresh indicator without the default shadow (DESIGN.md: flat; only toast and pill float). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlatIndicator(state: PullToRefreshState, refreshing: Boolean, modifier: Modifier) {
    PullToRefreshDefaults.IndicatorBox(
        state = state,
        isRefreshing = refreshing,
        modifier = modifier,
        containerColor = WeColors.surface2,
        elevation = 0.dp,
    ) {
        if (refreshing) {
            CircularProgressIndicator(strokeWidth = 2.5.dp, color = WeColors.accent, modifier = Modifier.size(20.dp))
        } else {
            CircularProgressIndicator(
                progress = { state.distanceFraction },
                strokeWidth = 2.5.dp,
                color = WeColors.accent,
                trackColor = Color.Transparent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun tileType(layout: BrowseLayout) = "tile-" + layout.wire

@Composable
private fun ResultsGrid(
    results: BrowseResults,
    link: LinkState,
    actions: BrowseActions,
    gridState: LazyGridState,
    layout: BrowseLayout,
    top: Dp,
    isDownloaded: (Long) -> Boolean,
    favorites: Set<Long>,
) {
    val items = results.items
    val onFavorite = actions.onFavorite
    // Infinite scroll: near the end of what is loaded, ask for the next page. Keyed on the
    // item count so a page that leaves the end on screen asks again.
    LaunchedEffect(gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (last, total) -> if (total > 0 && last >= total - 1 - PREFETCH_ITEMS) actions.onLoadMore() }
    }
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { actions.onScrolled(maxOf(0, it - HEADER_ITEMS)) }
    }
    val list = layout == BrowseLayout.LIST
    val side = if (list) 0.dp else WeSpacing.gutter
    LazyVerticalGrid(
        columns = GridCells.Fixed(layout.columns),
        state = gridState,
        contentPadding = PaddingValues(start = side, end = side, top = top, bottom = WeSpacing.section),
        horizontalArrangement = Arrangement.spacedBy(if (layout == BrowseLayout.G2) 6.dp else 4.dp),
        modifier = Modifier.fillMaxSize().testTag(BROWSE_GRID_TAG),
    ) {
        item(key = "count", span = { GridItemSpan(maxLineSpan) }, contentType = "count") {
            CountLine(results, link, Modifier.padding(horizontal = if (list) WeSpacing.row else 4.dp).testTag(BROWSE_COUNT_TAG))
        }
        items(items, key = { it.id }, contentType = { tileType(layout) }) { item ->
            if (list) {
                WorkshopListRow(
                    item = item,
                    favorite = item.id in favorites,
                    downloaded = isDownloaded(item.id),
                    onClick = { actions.onOpen(item) },
                    onFavorite = onFavorite?.let { f -> { f(item) } },
                    modifier = Modifier.testTag(BROWSE_TILE_TAG),
                    image = { Thumb(item.previewUrl, Thumbnails.LIST_SIZE, Modifier.matchParentSize()) },
                )
            } else {
                WorkshopTile(
                    item = item,
                    density = layout.density,
                    favorite = item.id in favorites,
                    downloaded = isDownloaded(item.id),
                    onClick = { actions.onOpen(item) },
                    onFavorite = onFavorite?.let { f -> { f(item) } },
                    modifier = Modifier.testTag(BROWSE_TILE_TAG),
                    image = { Thumb(item.previewUrl, Thumbnails.GRID_SIZE, Modifier.matchParentSize()) },
                )
            }
        }
        when {
            results.error != null -> item(key = "error", span = { GridItemSpan(maxLineSpan) }, contentType = "error") {
                MoreError(results.error, link, actions.onRetry)
            }
            results.loading -> item(key = "loading", span = { GridItemSpan(maxLineSpan) }, contentType = "loading") {
                SkeletonLine(layout, Modifier.semantics { contentDescription = "Loading more" })
            }
            results.paused && results.hasMore -> item(key = "paused", span = { GridItemSpan(maxLineSpan) }, contentType = "paused") {
                KeepLooking(results, actions.onContinue, Modifier.padding(horizontal = if (list) WeSpacing.row else 4.dp))
            }
            !results.hasMore && !results.restored -> item(key = "end", span = { GridItemSpan(maxLineSpan) }, contentType = "end") {
                Text(
                    "End of list (${items.size} ${if (items.size == 1) "item" else "items"})",
                    style = WeType.caption, color = WeColors.text2,
                    modifier = Modifier.fillMaxWidth().padding(vertical = WeSpacing.section, horizontal = if (list) WeSpacing.row else 0.dp),
                )
            }
        }
    }
}

/**
 * "1.2M results", plus the connection when it matters. 12 sp, scrolls with the grid. With a
 * size limit Steam's total still counts the larger items, so it says what it counts: "4.8k
 * match the other filters · 12 larger items hidden" (up to two lines at large text).
 */
@Composable
private fun CountLine(results: BrowseResults, link: LinkState, modifier: Modifier = Modifier) {
    Text(
        countText(results, link),
        style = WeType.captionNum,
        color = WeColors.text2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
    )
}

/** The count line's text (see [CountLine]). */
fun countText(results: BrowseResults, link: LinkState): String {
    val total = results.total
    val limited = results.maxSizeMb != null
    val count = when {
        total == null -> ""
        limited -> RecordLine.compactNumber(total) + (if (total == 1L) " matches" else " match") + " the other filters"
        total == 1L -> "1 result"
        else -> RecordLine.compactNumber(total) + " results"
    }
    val hidden = if (limited) SizeFilter.hiddenText(results.hidden) else null
    val status = when {
        link is LinkState.Connecting && (results.restored || results.loading) -> "Connecting to Steam…"
        results.restored && results.refreshing -> "Saved results, checking for new ones…"
        else -> null
    }
    return listOfNotNull(count.ifEmpty { null }, hidden, status).joinToString(" · ")
}

/** The end of the grid after a load stopped at the size cap: what happened and Load more. */
@Composable
private fun KeepLooking(results: BrowseResults, onContinue: () -> Unit, modifier: Modifier = Modifier) {
    val limit = results.maxSizeMb?.let { SizeFilter.label(it).replace(' ', '\u00A0') } ?: "" // "5 MB" never breaks
    Row(
        modifier.fillMaxWidth().padding(vertical = WeSpacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Most items after these are larger than $limit.",
            style = WeType.caption, color = WeColors.text2,
            modifier = Modifier.weight(1f).padding(end = WeSpacing.gutter),
        )
        WeButton("Load more", onClick = onContinue, kind = WeButtonKind.QUIET, modifier = Modifier.testTag(KEEP_LOOKING_TAG))
    }
}

/** No item under the size limit yet, after a full round of Steam pages: say so and offer the ways on. */
@Composable
private fun NothingSmallYet(results: BrowseResults, actions: BrowseActions) {
    val limit = results.maxSizeMb?.let { SizeFilter.label(it).replace(' ', '\u00A0') } ?: "" // "5 MB" never breaks
    StateBox(
        "Nothing up to $limit yet",
        "The first ${"%,d".format(java.util.Locale.ROOT, results.hidden)} results are all larger. Load more, or change the size limit.",
    ) {
        WeButton("Load more", onClick = actions.onContinue, kind = WeButtonKind.PRIMARY, modifier = Modifier.testTag(KEEP_LOOKING_TAG))
        WeButton("Remove size limit", onClick = actions.onClearSizeLimit, kind = WeButtonKind.FILLED)
        WeButton("Filters", onClick = actions.onOpenFilters, kind = WeButtonKind.QUIET)
    }
}

/** One line of flat placeholders in the shape of the layout's tiles or rows: no shimmer. */
@Composable
private fun SkeletonLine(layout: BrowseLayout, modifier: Modifier = Modifier) {
    when (layout) {
        BrowseLayout.LIST -> SkeletonListRow(modifier)
        else -> Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (layout == BrowseLayout.G2) 6.dp else 4.dp)) {
            repeat(layout.columns) { SkeletonTile(layout, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SkeletonTile(layout: BrowseLayout, modifier: Modifier = Modifier) {
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(WeColors.surface2, WeShapes.control))
        Box(Modifier.padding(start = 2.dp, top = 8.dp).fillMaxWidth(0.8f).height(12.dp).background(WeColors.surface2, WeShapes.tinyMark))
        if (layout == BrowseLayout.G2) {
            Box(Modifier.padding(start = 2.dp, top = 6.dp).fillMaxWidth(0.6f).height(12.dp).background(WeColors.surface2, WeShapes.tinyMark))
        }
        Box(Modifier.padding(start = 2.dp, top = 6.dp, bottom = 12.dp).fillMaxWidth(0.5f).height(10.dp).background(WeColors.surface2, WeShapes.tinyMark))
    }
}

/** A list row's placeholder: 64 dp square and two lines, the row's height (8 + 64 + 8 + hairline). */
@Composable
private fun SkeletonListRow(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = WeSpacing.row, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).background(WeColors.surface2, WeShapes.control))
            Column(Modifier.weight(1f).padding(start = WeSpacing.row, end = WeSpacing.row)) {
                Box(Modifier.fillMaxWidth(0.8f).height(12.dp).background(WeColors.surface2, WeShapes.tinyMark))
                Box(Modifier.padding(top = 10.dp).fillMaxWidth(0.55f).height(10.dp).background(WeColors.surface2, WeShapes.tinyMark))
            }
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

/** First page loading: placeholders in the current layout, and a calm line while the connection is being made. */
@Composable
private fun FirstLoad(link: LinkState, layout: BrowseLayout) {
    val list = layout == BrowseLayout.LIST
    Column(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            // Rows keep their natural height; the ones below the fold are simply cut off.
            .verticalScroll(rememberScrollState(), enabled = false)
            .padding(horizontal = if (list) 0.dp else WeSpacing.gutter)
            .semantics { contentDescription = "Loading" },
    ) {
        val line = when (link) {
            is LinkState.Connecting -> if (link.attempt > 1) "Connecting to Steam… (try ${link.attempt})" else "Connecting to Steam…"
            LinkState.Down -> "Connecting to Steam…"
            else -> ""
        }
        Text(
            line, style = WeType.caption, color = WeColors.text2, maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(start = if (list) WeSpacing.row else 4.dp, top = 6.dp, bottom = 6.dp),
        )
        repeat(if (list) 9 else 4) { SkeletonLine(layout) }
    }
}

/** Empty, error and offline states: left-aligned title, one line of explanation, buttons below; no card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateBox(title: String, text: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeSpacing.section, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) {
        Text(title, style = WeType.title, color = WeColors.text)
        Text(text, style = WeType.body, color = WeColors.text2)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
            verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
            modifier = Modifier.padding(top = 4.dp),
        ) { content() }
    }
}

@Composable
private fun FirstLoadError(error: String, link: LinkState, onRetry: () -> Unit) {
    if (link is LinkState.Offline) {
        StateBox("No saved results for this search", "Results appear when the phone is online again. The app retries by itself (${link.reason}).") {
            WeButton("Retry", onClick = onRetry, kind = WeButtonKind.PRIMARY)
        }
    } else {
        StateBox("Couldn't load wallpapers", error.replaceFirstChar { it.uppercase() } + ".") {
            WeButton("Retry", onClick = onRetry, kind = WeButtonKind.PRIMARY)
        }
    }
}

@Composable
private fun MoreError(error: String, link: LinkState, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = WeSpacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(if (link is LinkState.Offline) "Offline" else "Couldn't load more", style = WeType.strong, color = WeColors.text)
            Text(error, style = WeType.caption, color = WeColors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        WeButton("Retry", onClick = onRetry, kind = WeButtonKind.TEXT)
    }
}

/**
 * No results. Clear search drops only the text; Clear all removes every tag (the defaults
 * too), the text, a non-default sort and the size limit; Reset to defaults brings back Scene,
 * Video and Everyone with any size. Buttons that would change nothing are left out. When the
 * size limit hid everything, the title and text say so and Remove size limit comes first.
 */
@Composable
private fun EmptyResults(filter: FilterState, results: BrowseResults, actions: BrowseActions) {
    val limit = filter.maxSizeMb
    val allLarger = limit != null && results.hidden > 0
    StateBox(
        if (allLarger) "No results up to ${SizeFilter.label(limit!!).replace(' ', '\u00A0')}" else "No results",
        if (allLarger) {
            val n = results.hidden
            if (n == 1) "The one item that matches the other filters is larger."
            else "All ${"%,d".format(java.util.Locale.ROOT, n)} items that match the other filters are larger."
        } else {
            "Change the search or the filters, or start again from the defaults."
        },
    ) {
        if (limit != null) WeButton("Remove size limit", onClick = actions.onClearSizeLimit, kind = WeButtonKind.FILLED)
        if (filter.q.isNotBlank()) WeButton("Clear search", onClick = actions.onClearSearch, kind = WeButtonKind.FILLED)
        if (Filters.countTags(filter) > 0 || filter.q.isNotBlank() || !Filters.isDefaultSort(filter) || limit != null) {
            WeButton("Clear all", onClick = actions.onClearAll, kind = WeButtonKind.FILLED)
        }
        if (filter.tags != Filters.DEFAULT_STATE.tags || filter.match != "group" || limit != null) {
            WeButton("Reset to defaults", onClick = actions.onDefaults, kind = WeButtonKind.FILLED)
        }
        WeButton("Filters", onClick = actions.onOpenFilters, kind = WeButtonKind.QUIET)
    }
}
