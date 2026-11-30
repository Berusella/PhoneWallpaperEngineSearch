package io.github.berusella.wesearch.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.SortMenu
import io.github.berusella.wesearch.steam.BrowseResults
import io.github.berusella.wesearch.steam.LinkState
import io.github.berusella.wesearch.ui.components.QuickToggle
import io.github.berusella.wesearch.ui.components.SortChip
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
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
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onDefaults: () -> Unit = {},
    val onOpen: (WorkshopItem) -> Unit = {},
    val onScrolled: (Int) -> Unit = {},
)

/** Grid items before the first tile (the result count line). */
private const val HEADER_ITEMS = 1

/** Ask for the next page when fewer than this many items are left below the viewport (plan: 9). */
private const val PREFETCH_ITEMS = 9

const val BROWSE_GRID_TAG = "browse-grid"
const val BROWSE_TILE_TAG = "browse-tile"

/**
 * The Browse screen: search, the sort menu and the Mobile/Portrait toggles on top, then the
 * result count and a 3-column grid. Stateless: everything comes in as values, so the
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
    isDownloaded: (Long) -> Boolean = { false },
) {
    Column(modifier.fillMaxSize().background(WeColors.bg)) {
        BrowseBar(filter, search, actions)
        val items = results.items
        // Stays on screen (the count line scrolls away): the grid is the saved one.
        if (items.isNotEmpty() && link is LinkState.Offline) OfflineBanner(actions.onRetry)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                items.isNotEmpty() -> PullToRefreshBox(
                    isRefreshing = results.refreshing && !results.restored,
                    onRefresh = actions.onRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ResultsGrid(results, link, actions, gridState, isDownloaded)
                }
                results.error != null -> FirstLoadError(results.error, link, actions.onRetry)
                results.loading || results.hasMore -> FirstLoad(link)
                else -> EmptyResults(filter, actions)
            }
        }
    }
}

@Composable
private fun BrowseBar(filter: FilterState, search: String, actions: BrowseActions) {
    val mobileOn = remember(filter) { QuickToggles.quickOn(filter, QuickToggles.Quick.MOBILE) }
    val portraitOn = remember(filter) { QuickToggles.quickOn(filter, QuickToggles.Quick.PORTRAIT) }
    Column(Modifier.fillMaxWidth().background(WeColors.bg)) {
        SearchField(
            text = search,
            onChange = actions.onSearchChange,
            onSubmit = actions.onSearchSubmit,
            onClear = actions.onClearSearch,
            modifier = Modifier.padding(start = WeSpacing.gutter, end = WeSpacing.gutter, top = 6.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = WeSpacing.gutter),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SortMenuButton(filter, actions.onSort)
            QuickToggle("Mobile", on = mobileOn, onClick = { actions.onQuick(QuickToggles.Quick.MOBILE) })
            QuickToggle("Portrait", on = portraitOn, onClick = { actions.onQuick(QuickToggles.Quick.PORTRAIT) })
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

/** 44 dp search field: icon, text (16 sp, as every input), clear button while there is text. */
@Composable
private fun SearchField(text: String, onChange: (String) -> Unit, onSubmit: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    // Back first leaves the field (plan: clear search focus before popping screens).
    BackHandler(enabled = focused) { focus.clearFocus() }
    BasicTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        textStyle = WeType.input.copy(color = WeColors.text),
        cursorBrush = SolidColor(WeColors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = {
            onSubmit()
            focus.clearFocus()
        }),
        modifier = modifier
            .fillMaxWidth()
            .height(WeSpacing.target)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "Search wallpapers" },
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxSize()
                    .background(WeColors.surface2, WeShapes.control)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(WeIcons.search, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text("Search wallpapers", style = WeType.input, color = WeColors.text2, maxLines = 1)
                    inner()
                }
                if (text.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(WeSpacing.target)
                            .clickable(onClick = onClear)
                            .semantics { contentDescription = "Clear search" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(WeIcons.close, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(18.dp))
                    }
                } else {
                    Spacer(Modifier.width(12.dp))
                }
            }
        },
    )
}

/** One menu for sort and time range ("Popular this week", ...). */
@Composable
private fun SortMenuButton(filter: FilterState, onSort: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = remember(filter.sort, filter.days) { SortMenu.label(filter) }
    Box {
        SortChip(label, onClick = { open = true }, modifier = Modifier.testTag("sort-menu"))
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = WeShapes.control,
            containerColor = WeColors.surface2,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(WeSpacing.hairline, WeColors.lineStrong),
        ) {
            val current = SortMenu.value(filter)
            for (o in SortMenu.options(filter.q.isNotBlank(), filter.sort)) {
                val selected = o.value == current
                DropdownMenuItem(
                    text = {
                        Text(
                            o.label,
                            style = if (selected) WeType.strong else WeType.body,
                            color = if (selected) WeColors.accent else WeColors.text,
                        )
                    },
                    leadingIcon = {
                        if (selected) Icon(WeIcons.check, contentDescription = "Selected", tint = WeColors.accent, modifier = Modifier.size(18.dp))
                        else Spacer(Modifier.size(18.dp))
                    },
                    onClick = {
                        open = false
                        if (!selected) onSort(o.value)
                    },
                    modifier = Modifier.heightIn(min = WeSpacing.target),
                )
            }
        }
    }
}

@Composable
private fun ResultsGrid(
    results: BrowseResults,
    link: LinkState,
    actions: BrowseActions,
    gridState: LazyGridState,
    isDownloaded: (Long) -> Boolean,
) {
    val items = results.items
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
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        contentPadding = PaddingValues(start = WeSpacing.gutter, end = WeSpacing.gutter, bottom = WeSpacing.section),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize().testTag(BROWSE_GRID_TAG),
    ) {
        item(key = "count", span = { GridItemSpan(maxLineSpan) }, contentType = "count") {
            CountLine(results, link)
        }
        items(items, key = { it.id }, contentType = { "tile" }) { item ->
            WorkshopTile(
                item = item,
                density = RecordLine.Density.G3,
                favorite = false,
                downloaded = isDownloaded(item.id),
                onClick = { actions.onOpen(item) },
                onFavorite = null,
                modifier = Modifier.testTag(BROWSE_TILE_TAG),
                image = { Thumb(item.previewUrl, Thumbnails.GRID_SIZE, Modifier.matchParentSize()) },
            )
        }
        when {
            results.error != null -> item(key = "error", span = { GridItemSpan(maxLineSpan) }, contentType = "error") {
                MoreError(results.error, link, actions.onRetry)
            }
            results.loading -> item(key = "loading", span = { GridItemSpan(maxLineSpan) }, contentType = "loading") {
                SkeletonRow(Modifier.semantics { contentDescription = "Loading more" })
            }
            !results.hasMore && !results.restored -> item(key = "end", span = { GridItemSpan(maxLineSpan) }, contentType = "end") {
                Text(
                    "End of list (${items.size} ${if (items.size == 1) "item" else "items"})",
                    style = WeType.caption, color = WeColors.text2,
                    modifier = Modifier.fillMaxWidth().padding(vertical = WeSpacing.section),
                )
            }
        }
    }
}

/** "1.2M results", plus the connection when it matters. 12 sp, scrolls with the grid. */
@Composable
private fun CountLine(results: BrowseResults, link: LinkState) {
    val total = results.total
    val count = when (total) {
        null -> ""
        1L -> "1 result"
        else -> RecordLine.compactNumber(total) + " results"
    }
    val status = when {
        link is LinkState.Connecting && (results.restored || results.loading) -> "Connecting to Steam…"
        results.restored && results.refreshing -> "Saved results, checking for new ones…"
        else -> null
    }
    Text(
        listOfNotNull(count.ifEmpty { null }, status).joinToString(" · "),
        style = WeType.captionNum,
        color = WeColors.text2,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    )
}

/** Flat placeholders in the shape of the tiles: no shimmer. */
@Composable
private fun SkeletonRow(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { SkeletonTile(Modifier.weight(1f)) }
    }
}

@Composable
private fun SkeletonTile(modifier: Modifier = Modifier) {
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(WeColors.surface2, WeShapes.control))
        Box(Modifier.padding(start = 2.dp, top = 8.dp).fillMaxWidth(0.8f).height(12.dp).background(WeColors.surface2, WeShapes.tinyMark))
        Box(Modifier.padding(start = 2.dp, top = 6.dp, bottom = 12.dp).fillMaxWidth(0.5f).height(10.dp).background(WeColors.surface2, WeShapes.tinyMark))
    }
}

/** First page loading: skeleton grid, and a calm line while the connection is being made. */
@Composable
private fun FirstLoad(link: LinkState) {
    Column(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            // Rows keep their natural height; the ones below the fold are simply cut off.
            .verticalScroll(rememberScrollState(), enabled = false)
            .padding(horizontal = WeSpacing.gutter)
            .semantics { contentDescription = "Loading" },
    ) {
        val line = when (link) {
            is LinkState.Connecting -> if (link.attempt > 1) "Connecting to Steam… (try ${link.attempt})" else "Connecting to Steam…"
            LinkState.Down -> "Connecting to Steam…"
            else -> ""
        }
        Text(
            line, style = WeType.caption, color = WeColors.text2, maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
        )
        repeat(4) { SkeletonRow() }
    }
}

/** Empty, error and offline states: left-aligned title, one line of explanation, buttons below; no card. */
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
        Row(horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter), modifier = Modifier.padding(top = 4.dp)) { content() }
    }
}

@Composable
private fun FirstLoadError(error: String, link: LinkState, onRetry: () -> Unit) {
    if (link is LinkState.Offline) {
        StateBox("Can't reach Steam", "Check the internet connection. The app tries again by itself (${link.reason}).") {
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

@Composable
private fun EmptyResults(filter: FilterState, actions: BrowseActions) {
    StateBox("No results", "Change the search or go back to the default filters.") {
        if (filter.q.isNotBlank()) WeButton("Clear search", onClick = actions.onClearSearch, kind = WeButtonKind.FILLED)
        WeButton("Defaults", onClick = actions.onDefaults, kind = WeButtonKind.FILLED)
    }
}

/** Full-width warn-tint banner (DESIGN.md): offline, the grid shows saved results. */
@Composable
private fun OfflineBanner(onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(WeColors.warnTint)
            .padding(start = WeSpacing.row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(WeIcons.cloudOff, contentDescription = null, tint = WeColors.warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(WeSpacing.gutter))
        Text("Offline. Showing saved results.", style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f))
        WeButton("Retry", onClick = onRetry, kind = WeButtonKind.TEXT)
    }
}
