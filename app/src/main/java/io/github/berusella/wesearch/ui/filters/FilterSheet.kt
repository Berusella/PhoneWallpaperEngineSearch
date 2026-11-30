package io.github.berusella.wesearch.ui.filters

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.DEFAULT_GROUPS
import io.github.berusella.wesearch.logic.FilterSheetModel
import io.github.berusella.wesearch.logic.FilterState
import io.github.berusella.wesearch.logic.Filters
import io.github.berusella.wesearch.logic.GroupModel
import io.github.berusella.wesearch.logic.Preset
import io.github.berusella.wesearch.logic.Presets
import io.github.berusella.wesearch.logic.SizeFilter
import io.github.berusella.wesearch.logic.TagRowModel
import io.github.berusella.wesearch.logic.TagValue
import io.github.berusella.wesearch.ui.components.ChoiceChip
import io.github.berusella.wesearch.ui.components.PresetChip
import io.github.berusella.wesearch.ui.components.TriState
import io.github.berusella.wesearch.ui.components.TriStateTagRow
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import kotlinx.coroutines.launch

/** What the filter sheet can ask for. */
class FilterSheetActions(
    val onCycle: (String) -> Unit = {},
    val onMatch: (String) -> Unit = {},
    /** File size: at most this many MB, null for Any. */
    val onMaxSize: (Int?) -> Unit = {},
    val onShowWebApp: (Boolean) -> Unit = {},
    val onClearAll: () -> Unit = {},
    val onDefaults: () -> Unit = {},
    val onApply: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onApplyPreset: (String) -> Unit = {},
    val onSavePreset: (String) -> Unit = {},
    val onRenamePreset: (String, String) -> Unit = { _, _ -> },
    val onDeletePreset: (String) -> Unit = {},
)

/** Which preset dialog is open. */
sealed interface PresetDialog {
    data object Save : PresetDialog
    data class Rename(val id: String) : PresetDialog
    data class Delete(val id: String) : PresetDialog
}

/**
 * The sheet's own UI state: the "Find a tag" text, the long groups the user expanded, the
 * open preset dialog and its text. Expanded groups survive closing the sheet (as in the web
 * app); the search text starts empty each time the sheet opens.
 */
@Stable
class FilterSheetUiState(query: String = "", expanded: Set<String> = emptySet(), dialog: PresetDialog? = null, dialogText: String = "") {
    var query by mutableStateOf(query)
    var expanded by mutableStateOf(expanded)
    var dialog by mutableStateOf(dialog)
    var dialogText by mutableStateOf(dialogText)
}

const val TAG_FIND_TAG = "tag-find"
const val SHEET_LIST_TAG = "sheet-list"
const val FILTER_APPLY_TAG = "filter-apply"
const val SIZE_CUSTOM_TAG = "size-custom"
/** A File size choice: "size-any", "size-50", ... */
fun sizeChoiceTag(mb: Int?) = "size-" + (mb?.toString() ?: "any")
fun tagRowTag(key: String) = "tag-$key"

/**
 * The filter sheet as a near-full-height ModalBottomSheet: flat, 6 dp top corners, a
 * standard handle mark, no shadow. Back, a tap on the scrim or a swipe down close it and
 * drop the draft; Apply commits. Shown while [draft] is not null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheetHost(
    draft: FilterState?,
    presets: List<Preset>,
    showWebApp: Boolean,
    actions: FilterSheetActions,
    ui: FilterSheetUiState,
) {
    if (draft == null) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // Close with the sheet's own animation first, then tell the caller.
    fun hideThen(then: () -> Unit) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { then() }
    }
    val wrapped = FilterSheetActions(
        onCycle = actions.onCycle,
        onMatch = actions.onMatch,
        onMaxSize = actions.onMaxSize,
        onShowWebApp = actions.onShowWebApp,
        onClearAll = actions.onClearAll,
        onDefaults = actions.onDefaults,
        onApply = { hideThen(actions.onApply) },
        onClose = { hideThen(actions.onClose) },
        onApplyPreset = { id -> hideThen { actions.onApplyPreset(id) } },
        onSavePreset = actions.onSavePreset,
        onRenamePreset = actions.onRenamePreset,
        onDeletePreset = actions.onDeletePreset,
    )
    val topGap = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp
    ModalBottomSheet(
        onDismissRequest = actions.onClose,
        sheetState = sheetState,
        shape = WeShapes.sheet,
        containerColor = WeColors.surface,
        contentColor = WeColors.text,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.6f),
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            FilterSheetContent(
                draft, presets, showWebApp, wrapped, ui,
                modifier = Modifier.height(maxHeight - topGap).navigationBarsPadding().imePadding(),
            )
        }
    }
    PresetDialogs(ui, presets, wrapped)
}

/**
 * The sheet's content: header, sticky "Find a tag", then (scrolling) the help line, the
 * presets quick row, File size, the 9 tag groups, the match mode and preset management; Clear all,
 * Defaults and Apply stay at the bottom. Stateless apart from [ui].
 */
@Composable
fun FilterSheetContent(
    draft: FilterState,
    presets: List<Preset>,
    showWebApp: Boolean,
    actions: FilterSheetActions,
    ui: FilterSheetUiState,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val groups = remember(draft, showWebApp, ui.expanded, ui.query) {
        FilterSheetModel.groups(DEFAULT_GROUPS, draft, showWebApp, ui.expanded, ui.query)
    }
    val searching = ui.query.isNotBlank()
    Column(modifier.fillMaxWidth().background(WeColors.surface, WeShapes.sheet)) {
        SheetHeader(onClose = actions.onClose)
        FindField(ui.query, onChange = { ui.query = it.take(60) })
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Two tag rows per line from a 328 dp content width (a 360 dp phone); one below that.
            val twoColumns = maxWidth >= 360.dp
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(SHEET_LIST_TAG)) {
                if (!searching) {
                    item(key = "help", contentType = "note") {
                        Note(
                            "Tap a tag to include it, again to exclude it, a third time to clear it. Numbers are Workshop totals.",
                            Modifier.padding(start = WeSpacing.section, end = WeSpacing.section, top = WeSpacing.row),
                        )
                    }
                    if (presets.isNotEmpty()) item(key = "preset-row", contentType = "preset-row") { PresetRow(presets, actions.onApplyPreset) }
                    item(key = "size", contentType = "size") { SizeSection(draft.maxSizeMb, actions.onMaxSize) }
                }
                groups.forEachIndexed { i, g -> groupItems(g, showWebApp, twoColumns, actions, ui, divider = !(searching && i == 0)) }
                if (searching && groups.isEmpty()) {
                    item(key = "none", contentType = "note") {
                        Text(
                            "No tag contains “${ui.query.trim()}”.",
                            style = WeType.body, color = WeColors.text2,
                            modifier = Modifier.padding(WeSpacing.section),
                        )
                    }
                }
                if (!searching) {
                    item(key = "match", contentType = "match") { MatchSection(draft.match, actions.onMatch) }
                    item(key = "presets", contentType = "presets") { PresetSection(presets, ui, actions.onApplyPreset) }
                }
            }
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = WeSpacing.row, vertical = WeSpacing.gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WeButton("Clear all", onClick = actions.onClearAll, kind = WeButtonKind.TEXT)
            WeButton("Defaults", onClick = actions.onDefaults, kind = WeButtonKind.TEXT, description = "Reset to defaults")
            Spacer(Modifier.weight(1f))
            WeButton("Apply", onClick = actions.onApply, kind = WeButtonKind.PRIMARY, modifier = Modifier.widthIn(min = 120.dp).testTag(FILTER_APPLY_TAG))
        }
    }
}

@Composable
private fun SheetHeader(onClose: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        // The standard handle mark (decoration; the whole sheet drags).
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(width = 32.dp, height = 4.dp)
                .background(WeColors.lineStrong, WeShapes.tinyMark),
        )
        Text(
            "Filters", style = WeType.title, color = WeColors.text,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = WeSpacing.section, top = 4.dp).semantics { heading() },
        )
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 4.dp, top = 4.dp)
                .size(WeSpacing.target)
                .clickable(role = Role.Button, onClick = onClose)
                .semantics { contentDescription = "Close filters" },
            contentAlignment = Alignment.Center,
        ) { Icon(WeIcons.close, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(22.dp)) }
    }
}

/** The sticky "Find a tag" field (44 dp, 16 sp like every input). */
@Composable
private fun FindField(text: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BasicTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        textStyle = WeType.input.copy(color = WeColors.text),
        cursorBrush = SolidColor(WeColors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = WeSpacing.section, end = WeSpacing.section, bottom = WeSpacing.gutter)
            .height(WeSpacing.target)
            .semantics { contentDescription = "Find a tag" }
            .testTag(TAG_FIND_TAG),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxSize().background(WeColors.surface2, WeShapes.control).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(WeIcons.search, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text("Find a tag", style = WeType.input, color = WeColors.text2, maxLines = 1)
                    inner()
                }
                if (text.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(WeSpacing.target)
                            .clickable(onClick = { onChange("") })
                            .semantics { contentDescription = "Clear tag search" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(WeIcons.close, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(18.dp)) }
                } else {
                    Spacer(Modifier.width(12.dp))
                }
            }
        },
    )
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, style = WeType.caption, color = WeColors.text2, modifier = modifier)
}

@Composable
private fun PresetRow(presets: List<Preset>, onApply: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = WeSpacing.row)
            .semantics { contentDescription = "Apply a preset" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (p in presets) PresetChip(p.name, onClick = { onApply(p.id) }, summary = Presets.summary(p.state))
    }
}

private fun TagRowModel.tri(): TriState = when (value) {
    TagValue.INC -> TriState.INCLUDE
    TagValue.EXC -> TriState.EXCLUDE
    null -> TriState.OFF
}

/** One group: header with "N selected", tag rows two per line, Show all, and the group's switch and notes. */
private fun LazyListScope.groupItems(
    g: GroupModel,
    showWebApp: Boolean,
    twoColumns: Boolean,
    actions: FilterSheetActions,
    ui: FilterSheetUiState,
    divider: Boolean,
) {
    item(key = "head-" + g.name, contentType = "group-head") {
        Column {
            // No hairline right under the search field's own (the first group of a search).
            if (divider) {
                HorizontalDivider(
                    thickness = WeSpacing.hairline, color = WeColors.line,
                    modifier = Modifier.padding(top = WeSpacing.row),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = WeSpacing.section, end = WeSpacing.section, top = WeSpacing.row, bottom = 2.dp)
                    .semantics(mergeDescendants = true) { heading() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(g.name, style = WeType.strong, color = WeColors.text, modifier = Modifier.weight(1f))
                if (g.selected > 0) Text("${g.selected} selected", style = WeType.captionNum, color = WeColors.text2)
            }
        }
    }
    if (g.typeExtras) {
        item(key = "webapp-switch", contentType = "switch") { WebAppSwitch(showWebApp, actions.onShowWebApp) }
    }
    val lines = if (twoColumns) g.rows.chunked(2) else g.rows.map { listOf(it) }
    for (line in lines) {
        item(key = "row-" + line.first().key, contentType = "tag-line") {
            Row(Modifier.fillMaxWidth().padding(horizontal = WeSpacing.row), horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter)) {
                for (r in line) {
                    TriStateTagRow(
                        // "1080 x 1920" never breaks inside; the line breaks after "Portrait".
                        name = r.name.replace(" x ", "\u00A0x\u00A0"),
                        count = r.total?.toLong(),
                        state = r.tri(),
                        onClick = { actions.onCycle(r.key) },
                        enabled = !r.disabled,
                        modifier = Modifier.weight(1f).testTag(tagRowTag(r.key)),
                    )
                }
                if (line.size == 1 && twoColumns) Spacer(Modifier.weight(1f))
            }
        }
    }
    val count = g.collapsibleCount
    if (count != null) {
        item(key = "more-" + g.name, contentType = "more") {
            Box(Modifier.padding(start = 4.dp)) {
                WeButton(
                    if (g.collapsed) "Show all ($count)" else "Show fewer",
                    onClick = { ui.expanded = if (g.collapsed) ui.expanded + g.name else ui.expanded - g.name },
                    kind = WeButtonKind.TEXT,
                )
            }
        }
    }
    if (g.typeExtras) {
        item(key = "type-note", contentType = "note") {
            Column(Modifier.padding(horizontal = WeSpacing.section), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Note("The Wallpaper Engine Android app plays Video, and Scene after conversion (built in); not Web or Application.")
                if (g.applicationNote) Note("Application has no browsable items on the Workshop, so it can't be selected.")
            }
        }
    }
    if (g.sharedNote) {
        item(key = "shared-note", contentType = "note") {
            Note(
                "Names that are also in Genre (Anime, Abstract and others) are the same Steam tag, so they match " +
                    "wallpapers too. Add Category: Asset to see only assets.",
                Modifier.padding(horizontal = WeSpacing.section),
            )
        }
    }
}

/** "Show Web and Application types": the platform switch, recoloured with the tokens (off track outlined in `control`). */
@Composable
private fun WebAppSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = WeSpacing.target)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = WeSpacing.section),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Show Web and Application types", style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f))
        Switch(
            checked = on,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = WeColors.accentInk,
                checkedTrackColor = WeColors.accent,
                checkedBorderColor = WeColors.accent,
                uncheckedThumbColor = WeColors.control,
                uncheckedTrackColor = WeColors.surface2,
                uncheckedBorderColor = WeColors.control,
            ),
        )
    }
}

/**
 * File size: Any, 50 MB to 1 GB, or a custom number of MB typed in the last field of the row.
 * Typing drives the value as it goes (an empty field is Any); a choice or Clear all empties
 * the field again. Steam can't filter by size, so the note says what happens instead.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SizeSection(maxMb: Int?, onMaxSize: (Int?) -> Unit) {
    var text by remember { mutableStateOf("") }
    val custom = maxMb != null && maxMb !in SizeFilter.CHOICES
    val parsed = SizeFilter.parseCustom(text)
    val shown = when {
        text.isNotEmpty() && parsed == maxMb -> text // the field is what set the value (also "50")
        custom -> maxMb.toString() // a custom value from the committed filter or a preset
        parsed == null -> text // empty, or a wrong entry being corrected
        else -> "" // an older entry, replaced by a choice, Clear all or Defaults
    }
    val invalid = shown.isNotEmpty() && SizeFilter.parseCustom(shown) == null
    val fieldActive = shown.isNotEmpty() && !invalid
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line, modifier = Modifier.padding(top = WeSpacing.row))
        SectionTitle("File size")
        Note(
            "Larger items are left out as results load. Items without a size stay.",
            Modifier.padding(horizontal = WeSpacing.section),
        )
        FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(start = WeSpacing.section, end = WeSpacing.section, top = 4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val options: List<Int?> = listOf(null) + SizeFilter.CHOICES
            for (mb in options) {
                ChoiceChip(
                    label = if (mb == null) "Any" else SizeFilter.label(mb),
                    selected = !fieldActive && mb == maxMb,
                    onClick = {
                        text = ""
                        onMaxSize(mb)
                    },
                    modifier = Modifier.testTag(sizeChoiceTag(mb)),
                )
            }
            SizeField(shown, active = fieldActive, invalid = invalid, onChange = { t ->
                val digits = t.filter { it in '0'..'9' }.take(7)
                text = digits
                if (digits.isEmpty()) {
                    onMaxSize(null)
                } else {
                    SizeFilter.parseCustom(digits)?.let(onMaxSize)
                }
            })
        }
        if (invalid) {
            Text(
                "Enter a whole number of MB, 1 or more.",
                style = WeType.caption, color = WeColors.exc,
                modifier = Modifier.padding(horizontal = WeSpacing.section),
            )
        }
    }
}

/** The custom size: a 44 dp box (16 sp like every input) with "MB" after the number. */
@Composable
private fun SizeField(text: String, active: Boolean, invalid: Boolean, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val outline = when {
        invalid -> WeColors.exc
        active -> WeColors.accent
        else -> Color.Transparent
    }
    BasicTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        textStyle = WeType.input.copy(color = if (active) WeColors.accent else WeColors.text),
        cursorBrush = SolidColor(WeColors.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier
            .width(128.dp)
            .height(WeSpacing.target)
            .semantics { contentDescription = "Custom maximum size in MB" }
            .testTag(SIZE_CUSTOM_TAG),
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxSize()
                    .background(WeColors.surface2, WeShapes.control)
                    .border(WeSpacing.hairline, outline, WeShapes.control)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text("Custom", style = WeType.input, color = WeColors.text2, maxLines = 1)
                    inner()
                }
                if (text.isNotEmpty()) Text("MB", style = WeType.body, color = WeColors.text2, maxLines = 1)
            }
        },
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = WeType.strong, color = WeColors.text,
        modifier = Modifier.padding(start = WeSpacing.section, end = WeSpacing.section, top = WeSpacing.row, bottom = 4.dp).semantics { heading() },
    )
}

/** Combine included tags: three radio rows, each with a one-line explanation. */
@Composable
private fun MatchSection(match: String, onMatch: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line, modifier = Modifier.padding(top = WeSpacing.row))
        SectionTitle("Combine included tags")
        Column(Modifier.selectableGroup()) {
            for (m in Filters.MATCH_MODES) {
                val selected = m.value == match
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = WeSpacing.target)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onMatch(m.value) })
                        .padding(start = 4.dp, end = WeSpacing.section, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = null,
                        colors = RadioButtonDefaults.colors(selectedColor = WeColors.accent, unselectedColor = WeColors.control),
                        modifier = Modifier.size(WeSpacing.target),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(m.label, style = if (selected) WeType.strong else WeType.body, color = if (selected) WeColors.accent else WeColors.text)
                        Text(m.help, style = WeType.caption, color = WeColors.text2)
                    }
                }
            }
        }
        Note(
            "Excluded tags always hide every item that has one of them.",
            Modifier.padding(start = WeSpacing.section, end = WeSpacing.section, top = 4.dp),
        )
    }
}

/** Preset management: apply by tapping the name, Rename, Delete (asks first), Save current as preset. */
@Composable
private fun PresetSection(presets: List<Preset>, ui: FilterSheetUiState, onApply: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = WeSpacing.section)) {
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line, modifier = Modifier.padding(top = WeSpacing.row))
        SectionTitle("Presets")
        if (presets.isEmpty()) {
            Note("A preset keeps tags, Combine, file size, sort and search text.", Modifier.padding(horizontal = WeSpacing.section))
        }
        for (p in presets) PresetRowItem(p, ui, onApply)
        WeButton(
            "Save current as preset",
            onClick = {
                ui.dialogText = ""
                ui.dialog = PresetDialog.Save
            },
            kind = WeButtonKind.FILLED,
            modifier = Modifier.padding(start = WeSpacing.section, top = WeSpacing.gutter),
        )
    }
}

@Composable
private fun PresetRowItem(p: Preset, ui: FilterSheetUiState, onApply: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = WeSpacing.target).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = WeSpacing.target)
                .clip(WeShapes.control)
                .clickable(role = Role.Button, onClickLabel = "apply", onClick = { onApply(p.id) })
                .clearAndSetSemantics { contentDescription = "Apply preset " + p.name + ", " + Presets.summary(p.state) }
                .padding(horizontal = WeSpacing.row, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(p.name, style = WeType.label, color = WeColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(Presets.summary(p.state), style = WeType.caption, color = WeColors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        WeButton(
            "Rename",
            onClick = {
                ui.dialogText = p.name
                ui.dialog = PresetDialog.Rename(p.id)
            },
            kind = WeButtonKind.TEXT,
            description = "Rename preset ${p.name}",
        )
        WeButton("Delete", onClick = { ui.dialog = PresetDialog.Delete(p.id) }, kind = WeButtonKind.DANGER, description = "Delete preset ${p.name}")
    }
}
