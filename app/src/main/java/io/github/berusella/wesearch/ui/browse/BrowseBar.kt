package io.github.berusella.wesearch.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.ActiveChips
import io.github.berusella.wesearch.logic.AutoHideLogic
import io.github.berusella.wesearch.logic.BrowseLayout
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.QuickToggles
import io.github.berusella.wesearch.logic.SortMenu
import io.github.berusella.wesearch.ui.components.ActiveChip
import io.github.berusella.wesearch.ui.components.CHIP_GAP
import io.github.berusella.wesearch.ui.components.CHIP_PAD
import io.github.berusella.wesearch.ui.components.ClearAllChip
import io.github.berusella.wesearch.ui.components.FiltersButton
import io.github.berusella.wesearch.ui.components.QuickToggle
import io.github.berusella.wesearch.ui.components.ResetChip
import io.github.berusella.wesearch.ui.components.SortChip
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

/** The Browse bar's height: 6 + 44 (search row) + 44 (chip strip) + 1 (hairline). Fixed at every text size. */
val BAR_HEIGHT: Dp = 95.dp

/** Space between the controls of the chip strip. */
private val STRIP_GAP = 6.dp

/** How much of the next chip shows at the strip's edge (gap included), the cue that it scrolls. */
private val PEEK = 24.dp

/** Box plus gap inside a quick toggle; sort-chip chrome: padding, gap and the caret. */
private val TOGGLE_CHROME = CHIP_PAD * 2 + 14.dp + CHIP_GAP
private val SORT_CHROME = CHIP_PAD * 2 + CHIP_GAP + 18.dp

const val FILTERS_BUTTON_TAG = "filters-button"
const val LAYOUT_BUTTON_TAG = "layout-button"
const val SIZE_CHIP_TAG = "chip-size"
fun layoutOptionTag(l: BrowseLayout) = "layout-" + l.wire

/**
 * Whether the bar is slid away. Finger scrolls feed [onScroll] (through the screen's nested
 * scroll connection); every jump the app makes itself (restore, layout switch, new query) and
 * every reason to keep the bar (top of the list, short list, focused search) calls [reset].
 */
@Stable
class BarAutoHide(hidePx: Float, showPx: Float) {
    private val logic = AutoHideLogic(hidePx, showPx)
    var hidden by mutableStateOf(false)
        private set

    fun onScroll(dy: Float) {
        hidden = logic.onScroll(dy)
    }

    fun reset() {
        logic.reset()
        hidden = false
    }
}

@Composable
fun rememberBarAutoHide(): BarAutoHide {
    val d = LocalDensity.current
    return remember { BarAutoHide(with(d) { 24.dp.toPx() }, with(d) { 12.dp.toPx() }) }
}

/**
 * Row 1: search, layout picker, Filters (with the number of tags that differ from the
 * defaults, plus one for a size limit). Row 2: a sideways strip with the sort menu, Mobile,
 * Portrait, the size limit, one chip per tag that no active quick toggle shows, then Clear all. The sort label's width is worked out
 * from the strip's width and the toggles' measured labels, so both toggles are always whole
 * and the next chip peeks in at the edge, at any width and text size.
 */
@Composable
internal fun BrowseBar(
    filter: FilterState,
    search: String,
    layout: BrowseLayout,
    actions: BrowseActions,
    onSearchFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val changed = remember(filter) { Filters.changedFromDefaults(filter) }
    Column(modifier.fillMaxWidth().height(BAR_HEIGHT).background(WeColors.bg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = WeSpacing.gutter, end = WeSpacing.gutter, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchField(
                text = search,
                onChange = actions.onSearchChange,
                onSubmit = actions.onSearchSubmit,
                onClear = actions.onClearSearch,
                onFocus = onSearchFocus,
                modifier = Modifier.weight(1f),
            )
            LayoutMenuButton(layout, actions.onLayout)
            FiltersButton(changed, actions.onOpenFilters, Modifier.testTag(FILTERS_BUTTON_TAG))
        }
        ChipStrip(filter, actions)
        Spacer(Modifier.weight(1f))
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

@Composable
private fun ChipStrip(filter: FilterState, actions: BrowseActions) {
    val mobileOn = remember(filter) { QuickToggles.quickOn(filter, QuickToggles.Quick.MOBILE) }
    val portraitOn = remember(filter) { QuickToggles.quickOn(filter, QuickToggles.Quick.PORTRAIT) }
    val chips = remember(filter) { ActiveChips.chips(filter) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(WeSpacing.target)) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val width = maxWidth
        val labelMax = remember(width, density) {
            fun w(t: String): Dp = with(density) { measurer.measure(t, WeType.strong).size.width.toDp() }
            val toggles = w(QuickToggles.Quick.MOBILE.label) + w(QuickToggles.Quick.PORTRAIT.label) + TOGGLE_CHROME * 2
            // Only the start gutter is on screen; the end gutter is at the far end of the strip.
            (width - WeSpacing.gutter - toggles - STRIP_GAP * 2 - SORT_CHROME - PEEK).coerceIn(56.dp, 180.dp)
        }
        Row(
            Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = WeSpacing.gutter)
                .semantics { contentDescription = "Sort and filters" },
            horizontalArrangement = Arrangement.spacedBy(STRIP_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SortMenuButton(filter, actions.onSort, labelMax)
            QuickToggle(QuickToggles.Quick.MOBILE.label, on = mobileOn, onClick = { actions.onQuick(QuickToggles.Quick.MOBILE) })
            QuickToggle(QuickToggles.Quick.PORTRAIT.label, on = portraitOn, onClick = { actions.onQuick(QuickToggles.Quick.PORTRAIT) })
            for (c in chips) {
                if (c.kind == ActiveChips.Kind.MATCH) {
                    ResetChip(c.label, onClick = { actions.onRemoveChip(c) }, description = c.spoken)
                } else {
                    val size = c.kind == ActiveChips.Kind.SIZE
                    ActiveChip(
                        c.label, excluded = c.kind == ActiveChips.Kind.EXCLUDE, onRemove = { actions.onRemoveChip(c) },
                        description = c.spoken, modifier = Modifier.testTag(if (size) SIZE_CHIP_TAG else "chip-" + c.key),
                        sign = !size,
                    )
                }
            }
            if (ActiveChips.showClearAll(filter, chips)) ClearAllChip(onClick = actions.onClearAll, modifier = Modifier.testTag("chip-clear-all"))
        }
    }
}

/** 44 dp search field: icon, text (16 sp, as every input), clear button while there is text. */
@Composable
private fun SearchField(
    text: String,
    onChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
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
            .height(WeSpacing.target)
            .onFocusChanged {
                if (it.isFocused != focused) {
                    focused = it.isFocused
                    onFocus(it.isFocused)
                }
            }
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
                    if (text.isEmpty()) Text("Search", style = WeType.input, color = WeColors.text2, maxLines = 1)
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
private fun SortMenuButton(filter: FilterState, onSort: (String) -> Unit, labelMax: Dp) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = remember(filter.sort, filter.days) { SortMenu.label(filter) }
    Box {
        SortChip(label, onClick = { open = true }, modifier = Modifier.testTag("sort-menu"), maxLabelWidth = labelMax)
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
                MenuRow(o.label, selected = o.value == current, onClick = {
                    open = false
                    if (o.value != current) onSort(o.value)
                })
            }
        }
    }
}

fun layoutIcon(l: BrowseLayout): ImageVector = when (l) {
    BrowseLayout.G3 -> WeIcons.grid3
    BrowseLayout.G2 -> WeIcons.grid
    BrowseLayout.LIST -> WeIcons.list
}

/** 44 dp icon button showing the current layout; the menu offers the three. */
@Composable
internal fun LayoutMenuButton(layout: BrowseLayout, onLayout: (BrowseLayout) -> Unit, initiallyOpen: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    Box {
        Box(
            Modifier
                .size(WeSpacing.target)
                .clickable(role = Role.Button, onClick = { open = true })
                .semantics { contentDescription = "Layout: ${layout.label}" }
                .testTag(LAYOUT_BUTTON_TAG),
            contentAlignment = Alignment.Center,
        ) { Icon(layoutIcon(layout), contentDescription = null, tint = WeColors.text, modifier = Modifier.size(22.dp)) }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = WeShapes.control,
            containerColor = WeColors.surface2,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(WeSpacing.hairline, WeColors.lineStrong),
        ) {
            for (l in BrowseLayout.entries) {
                MenuRow(
                    l.label, selected = l == layout, icon = layoutIcon(l),
                    onClick = {
                        open = false
                        if (l != layout) onLayout(l)
                    },
                    modifier = Modifier.testTag(layoutOptionTag(l)),
                )
            }
        }
    }
}

/** A dropdown row: selected = accent check, accent 600 label (not colour alone). */
@Composable
private fun MenuRow(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val trailing: (@Composable () -> Unit)? = if (icon == null) null else {
        { Icon(icon, contentDescription = null, tint = if (selected) WeColors.accent else WeColors.text2, modifier = Modifier.size(20.dp)) }
    }
    DropdownMenuItem(
        text = {
            Text(
                label,
                style = if (selected) WeType.strong else WeType.body,
                color = if (selected) WeColors.accent else WeColors.text,
            )
        },
        leadingIcon = {
            if (selected) Icon(WeIcons.check, contentDescription = "Selected", tint = WeColors.accent, modifier = Modifier.size(18.dp))
            else Spacer(Modifier.size(18.dp))
        },
        trailingIcon = trailing,
        onClick = onClick,
        modifier = modifier.heightIn(min = WeSpacing.target),
    )
}
