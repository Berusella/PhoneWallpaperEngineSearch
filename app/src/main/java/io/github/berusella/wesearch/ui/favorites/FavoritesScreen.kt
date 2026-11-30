package io.github.berusella.wesearch.ui.favorites

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.browse.LayoutMenuButton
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
import weworkshop.steam.WorkshopItem

class FavoritesActions(
    val onOpen: (WorkshopItem) -> Unit = {},
    val onRemove: (WorkshopItem) -> Unit = {},
    val onLayout: (BrowseLayout) -> Unit = {},
    val onExport: () -> Unit = {},
    val onImport: () -> Unit = {},
)

const val FAV_GRID_TAG = "favorites-grid"
const val FAV_TILE_TAG = "favorites-tile"
const val FAV_MENU_TAG = "favorites-menu"

/**
 * The Favorites tab (favorites.js): the saved snapshots in the Browse layouts, newest first,
 * with the same layout menu; Export and Import in the bar's menu; the last export or import
 * result under the count. The heart removes (with Undo, from the caller's toast). Opening a
 * favorite works without Steam: the snapshot is the detail screen's instant data.
 */
@Composable
fun FavoritesScreen(
    items: List<WorkshopItem>,
    layout: BrowseLayout,
    message: String?,
    actions: FavoritesActions,
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    isDownloaded: (Long) -> Boolean = { false },
    menuInitiallyOpen: Boolean = false,
) {
    Column(modifier.fillMaxSize().background(WeColors.bg)) {
        TopBar("Favorites", action = {
            LayoutMenuButton(layout, actions.onLayout)
            MoreMenu(hasItems = items.isNotEmpty(), actions, menuInitiallyOpen)
        })
        if (items.isEmpty()) {
            Empty(message, actions)
        } else {
            Grid(items, layout, message, actions, gridState, isDownloaded)
        }
    }
}

@Composable
private fun Grid(
    items: List<WorkshopItem>,
    layout: BrowseLayout,
    message: String?,
    actions: FavoritesActions,
    gridState: LazyGridState,
    isDownloaded: (Long) -> Boolean,
) {
        val list = layout == BrowseLayout.LIST
        val side = if (list) 0.dp else WeSpacing.gutter
        LazyVerticalGrid(
            columns = GridCells.Fixed(layout.columns),
            state = gridState,
            contentPadding = PaddingValues(start = side, end = side, bottom = WeSpacing.section),
            horizontalArrangement = Arrangement.spacedBy(if (layout == BrowseLayout.G2) 6.dp else 4.dp),
            modifier = Modifier.fillMaxSize().testTag(FAV_GRID_TAG),
        ) {
            item(key = "count", span = { GridItemSpan(maxLineSpan) }, contentType = "count") {
                Column(Modifier.padding(horizontal = if (list) WeSpacing.row else 4.dp).padding(top = 6.dp, bottom = 6.dp)) {
                    Text(
                        if (items.size == 1) "1 item" else "${items.size} items",
                        style = WeType.captionNum, color = WeColors.text2,
                    )
                    if (message != null) Text(message, style = WeType.body, color = WeColors.text, modifier = Modifier.padding(top = 4.dp))
                }
            }
            items(items, key = { it.id }, contentType = { "fav-" + layout.wire }) { item ->
                if (list) {
                    WorkshopListRow(
                        item = item,
                        favorite = true,
                        downloaded = isDownloaded(item.id),
                        onClick = { actions.onOpen(item) },
                        onFavorite = { actions.onRemove(item) },
                        modifier = Modifier.testTag(FAV_TILE_TAG),
                        image = { Thumb(item.previewUrl, Thumbnails.LIST_SIZE, Modifier.matchParentSize()) },
                    )
                } else {
                    WorkshopTile(
                        item = item,
                        density = layout.density,
                        favorite = true,
                        downloaded = isDownloaded(item.id),
                        onClick = { actions.onOpen(item) },
                        onFavorite = { actions.onRemove(item) },
                        modifier = Modifier.testTag(FAV_TILE_TAG),
                        image = { Thumb(item.previewUrl, Thumbnails.GRID_SIZE, Modifier.matchParentSize()) },
                    )
                }
            }
        }
}

/** Empty state: left-aligned title, one line, Import below (DESIGN.md: no card). */
@Composable
private fun Empty(message: String?, actions: FavoritesActions) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeSpacing.section, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) {
        Text("No favorites yet", style = WeType.title, color = WeColors.text)
        Text(
            "Tap the heart on a wallpaper to keep it here. Favorites stay on this phone; Export saves them to a file, " +
                "and Import reads a file from this app or from the web app.",
            style = WeType.body, color = WeColors.text2,
        )
        if (message != null) Text(message, style = WeType.body, color = WeColors.text)
        Row(Modifier.padding(top = 4.dp)) {
            WeButton("Import", onClick = actions.onImport, kind = WeButtonKind.FILLED)
        }
    }
}

@Composable
private fun MoreMenu(hasItems: Boolean, actions: FavoritesActions, initiallyOpen: Boolean) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    Box {
        Box(
            Modifier
                .size(WeSpacing.target)
                .clickable(role = Role.Button, onClick = { open = true })
                .semantics { contentDescription = "Export or import" }
                .testTag(FAV_MENU_TAG),
            contentAlignment = Alignment.Center,
        ) { Icon(WeIcons.moreVert, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(22.dp)) }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = WeShapes.control,
            containerColor = WeColors.surface2,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(WeSpacing.hairline, WeColors.lineStrong),
        ) {
            DropdownMenuItem(
                text = { Text("Export to a file", style = WeType.body, color = if (hasItems) WeColors.text else WeColors.text2) },
                enabled = hasItems,
                onClick = {
                    open = false
                    actions.onExport()
                },
            )
            DropdownMenuItem(
                text = { Text("Import from a file", style = WeType.body, color = WeColors.text) },
                onClick = {
                    open = false
                    actions.onImport()
                },
            )
        }
    }
}
