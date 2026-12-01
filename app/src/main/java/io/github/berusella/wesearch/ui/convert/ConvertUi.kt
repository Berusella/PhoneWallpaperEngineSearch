@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.berusella.wesearch.ui.convert

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.convert.PhoneState
import io.github.berusella.wesearch.convert.PhoneStates
import io.github.berusella.wesearch.ui.components.ProgressBar
import io.github.berusella.wesearch.ui.components.StateWord
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import kotlinx.coroutines.launch
import weworkshop.mpkg.HeavyShader
import weworkshop.mpkg.Quality
import weworkshop.mpkg.ScenePlan

const val CONVERT_BUTTON_TAG = "convert-for-phone"
const val CONVERT_STATE_TAG = "convert-state"
const val CONVERT_SHEET_TAG = "convert-sheet"
const val CONVERT_SHEET_GO_TAG = "convert-sheet-go"
fun convertTag(id: Long) = "convert-$id"

/** What the conversion part of a row (or the detail screen's box) can do. */
class ConvertActions(
    /** Opens the quality sheet. */
    val onConvert: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onOpen: (PhoneState.Converted) -> Unit = {},
    val onDelete: () -> Unit = {},
)

/**
 * A downloaded Scene's way to the phone: one state line (icon plus words, never colour alone),
 * a 3 dp bar while it converts, the converted file's path and notes, and text actions. Sits
 * inside a Downloads row or the detail screen's box, without a frame of its own.
 */
@Composable
fun PhoneConvertBlock(
    state: PhoneState,
    actions: ConvertActions,
    modifier: Modifier = Modifier,
    id: Long = 0,
    /** False when the caller puts [PhoneConvertButtons] into its own action row (Downloads rows). */
    showActions: Boolean = true,
    /** The detail screen: "Convert for phone" is the next step there, so a full-width primary button. */
    prominent: Boolean = false,
) {
    Column(modifier.fillMaxWidth().testTag(convertTag(id)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (state) {
            PhoneState.NotConverted -> {
                Text("Wallpaper Engine on the phone imports a Scene only after it is converted.", style = WeType.caption, color = WeColors.text2)
                if (prominent) {
                    WeButton(
                        "Convert for phone", onClick = actions.onConvert, kind = WeButtonKind.PRIMARY,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag(CONVERT_BUTTON_TAG),
                    )
                } else if (showActions) {
                    Actions { PhoneConvertButtons(state, actions) }
                }
            }
            PhoneState.Queued -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).testTag(CONVERT_STATE_TAG)) { StateWord("Waiting to convert", WeColors.accent, WeIcons.download) }
                    WeButton("Cancel", onClick = actions.onCancel, kind = WeButtonKind.TEXT, description = "Cancel the conversion")
                }
            }
            is PhoneState.Converting -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).testTag(CONVERT_STATE_TAG)) { StateWord(state.text, WeColors.accent, WeIcons.download) }
                    WeButton(
                        if (state.cancelling) "Cancelling" else "Cancel", onClick = actions.onCancel, kind = WeButtonKind.TEXT,
                        enabled = !state.cancelling, description = "Cancel the conversion",
                    )
                }
                ProgressBar(state.fraction)
            }
            is PhoneState.Converted -> {
                if (state.outdated) {
                    Box(Modifier.testTag(CONVERT_STATE_TAG)) { StateWord("Converted with an older version", WeColors.warn, WeIcons.warning) }
                    Text(
                        "Convert again to get this version's fixes. The current file: ${state.sizeText.ifEmpty { "size unknown" }}.",
                        style = WeType.caption, color = WeColors.text2,
                    )
                } else {
                    Box(Modifier.testTag(CONVERT_STATE_TAG)) { StateWord(state.summary, WeColors.ok, WeIcons.check) }
                }
                Text(state.path, style = WeType.mono, color = WeColors.text2)
                // Notes from an older converter describe that file; they're hidden once it is outdated.
                if (!state.outdated) for (n in state.notes) Note(n)
                if (showActions) {
                    Actions {
                        PhoneConvertButtons(state, actions)
                        for (a in phoneMenuActions(state, actions)) WeButton(a.label, onClick = a.onClick, kind = if (a.danger) WeButtonKind.DANGER else WeButtonKind.TEXT)
                    }
                }
            }
            is PhoneState.Failed -> {
                Box(Modifier.testTag(CONVERT_STATE_TAG)) { StateWord("Conversion failed", WeColors.warn, WeIcons.warning) }
                Text(state.reason, style = WeType.body, color = WeColors.text2)
                state.previous?.let { p ->
                    Text("The earlier file is still there: ${p.summary.removePrefix("Converted · ")}.", style = WeType.caption, color = WeColors.text2)
                }
                if (showActions) {
                    Actions {
                        PhoneConvertButtons(state, actions)
                        for (a in phoneMenuActions(state, actions)) WeButton(a.label, onClick = a.onClick, kind = if (a.danger) WeButtonKind.DANGER else WeButtonKind.TEXT)
                    }
                }
            }
        }
    }
}

/** A note under a converted file; the heavy-scene warning stands out with an icon. */
@Composable
private fun Note(n: String) {
    if (n == HeavyShader.NOTE) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(WeIcons.warning, contentDescription = null, tint = WeColors.warn, modifier = Modifier.padding(top = 1.dp).size(14.dp))
            Text(n, style = WeType.caption, color = WeColors.warn)
        }
    } else {
        Text(n, style = WeType.caption, color = WeColors.text2)
    }
}

/** A secondary action of a conversion state (a Downloads row puts these into its menu). */
class PhoneMenuAction(val label: String, val onClick: () -> Unit, val danger: Boolean = false)

/** The actions besides [PhoneConvertButtons]' primary one. */
fun phoneMenuActions(state: PhoneState, actions: ConvertActions): List<PhoneMenuAction> = when (state) {
    is PhoneState.Converted -> listOfNotNull(
        if (state.outdated) PhoneMenuAction("Open in Wallpaper Engine", { actions.onOpen(state) }) else PhoneMenuAction("Convert again", actions.onConvert),
        PhoneMenuAction("Delete converted file", actions.onDelete, danger = true),
    )
    is PhoneState.Failed -> listOfNotNull(state.previous?.let { p -> PhoneMenuAction("Open in Wallpaper Engine", { actions.onOpen(p) }) })
    else -> emptyList()
}

/**
 * The primary text action of [state] (Queued and Converting have Cancel on their state line
 * instead); the others are [phoneMenuActions]. A file from an older converter gets Convert again.
 */
@Composable
fun PhoneConvertButtons(state: PhoneState, actions: ConvertActions) {
    when (state) {
        PhoneState.NotConverted -> WeButton(
            "Convert for phone", onClick = actions.onConvert, kind = WeButtonKind.TEXT, textColor = WeColors.accent,
            modifier = Modifier.testTag(CONVERT_BUTTON_TAG),
        )
        is PhoneState.Converted -> if (state.outdated) {
            WeButton("Convert again", onClick = actions.onConvert, kind = WeButtonKind.TEXT, textColor = WeColors.accent, modifier = Modifier.testTag(CONVERT_BUTTON_TAG))
        } else {
            WeButton("Open in Wallpaper Engine", onClick = { actions.onOpen(state) }, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
        }
        is PhoneState.Failed -> WeButton("Try again", onClick = actions.onConvert, kind = WeButtonKind.TEXT, textColor = WeColors.accent, modifier = Modifier.testTag(CONVERT_BUTTON_TAG))
        else -> Unit
    }
}

fun moreTag(id: Long) = "row-more-$id"

/** An item of [MoreMenu]. */
class MenuEntry(val label: String, val onClick: () -> Unit, val danger: Boolean = false, val tag: String? = null)

/** A ⋮ button with a dropdown of [entries] (a Downloads row's less common actions). */
@Composable
fun MoreMenu(entries: List<MenuEntry>, description: String, modifier: Modifier = Modifier, initiallyOpen: Boolean = false) {
    var open by remember { mutableStateOf(initiallyOpen) }
    Box(modifier) {
        Box(
            Modifier
                .size(WeSpacing.target)
                .clickable(role = Role.Button, onClick = { open = true })
                .semantics { contentDescription = description },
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
            for (e in entries) {
                DropdownMenuItem(
                    text = { Text(e.label, style = WeType.body, color = if (e.danger) WeColors.exc else WeColors.text) },
                    onClick = {
                        open = false
                        e.onClick()
                    },
                    modifier = e.tag?.let { Modifier.testTag(it) } ?: Modifier,
                )
            }
        }
    }
}

/** Text actions pulled to the column's edge (the buttons have 8 dp inner padding). */
@Composable
private fun Actions(content: @Composable () -> Unit) {
    FlowRow(Modifier.offset(x = (-8).dp)) { content() }
}

/** What the quality sheet shows: the item, the scene's plan once read (or why it couldn't be), the choice. */
data class QualitySheetUi(
    val title: String,
    val plan: ScenePlan?,
    val problem: String?,
    val selected: Quality,
    val screenLongEdge: Int,
)

/**
 * The quality picker as a bottom sheet (flat, 6 dp top corners, like the filter sheet): one radio
 * row per choice with the size the biggest texture gets, a line of help each, and Convert.
 * Pre-selected from Settings. Shown while [ui] is not null.
 */
@Composable
fun QualitySheetHost(ui: QualitySheetUi?, onSelect: (Quality) -> Unit, onConvert: (Quality) -> Unit, onClose: () -> Unit) {
    if (ui == null) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun hideThen(then: () -> Unit) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { then() }
    }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        shape = WeShapes.sheet,
        containerColor = WeColors.surface,
        contentColor = WeColors.text,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.6f),
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        QualitySheetContent(ui, onSelect, onConvert = { q -> hideThen { onConvert(q) } }, onClose = { hideThen(onClose) }, Modifier.navigationBarsPadding())
    }
}

@Composable
fun QualitySheetContent(ui: QualitySheetUi, onSelect: (Quality) -> Unit, onConvert: (Quality) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .background(WeColors.surface, WeShapes.sheet)
            .testTag(CONVERT_SHEET_TAG),
    ) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(start = WeSpacing.section, end = WeSpacing.section, top = WeSpacing.section),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Convert for phone", style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
            Text(ui.title, style = WeType.body, color = WeColors.text2, maxLines = 2)
            val largest = ui.plan?.largestColour
            val line = when {
                ui.problem != null -> null
                ui.plan == null -> "Reading the scene…"
                largest == null -> "This scene has no pictures to resize; every choice gives the same file."
                else -> "Biggest picture now: ${largest.width} × ${largest.height}. This screen: ${ui.screenLongEdge} pixels on the long side."
            }
            if (line != null) Text(line, style = WeType.caption, color = WeColors.text2, modifier = Modifier.padding(top = 4.dp))
            if (ui.problem != null) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(WeIcons.warning, contentDescription = null, tint = WeColors.warn, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                    Text(ui.problem, style = WeType.body, color = WeColors.warn)
                }
            }
            Column(Modifier.selectableGroup().padding(top = WeSpacing.gutter)) {
                for (q in Quality.entries) {
                    val on = q == ui.selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(q) })
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(
                            selected = on, onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = WeColors.accent, unselectedColor = WeColors.control),
                            modifier = Modifier.offset(x = (-12).dp).size(WeSpacing.target),
                        )
                        Column(Modifier.weight(1f).offset(x = (-12).dp).padding(top = 11.dp)) {
                            Text(
                                PhoneStates.optionLine(q, largest, ui.screenLongEdge),
                                style = if (on) WeType.strong.copy(fontFeatureSettings = "tnum") else WeType.bodyNum,
                                color = if (on) WeColors.accent else WeColors.text,
                            )
                            Text(PhoneStates.optionHelp(q), style = WeType.caption, color = WeColors.text2)
                        }
                    }
                }
            }
            Text(
                "The download folder is not changed. The file goes to Download/WE-Mpkg; an older one for this wallpaper is replaced once the new one is complete.",
                style = WeType.caption, color = WeColors.text2, modifier = Modifier.padding(top = 4.dp, bottom = WeSpacing.gutter),
            )
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = WeSpacing.gutter, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WeButton("Cancel", onClick = onClose, kind = WeButtonKind.TEXT)
            WeButton(
                "Convert", onClick = { onConvert(ui.selected) }, kind = WeButtonKind.PRIMARY, enabled = ui.problem == null,
                modifier = Modifier.testTag(CONVERT_SHEET_GO_TAG),
            )
        }
    }
}

/** Holder for the sheet's open item (AppRoot keeps one for Downloads and Detail). */
class QualitySheetState {
    var target by mutableStateOf<Pair<Long, String>?>(null)
    var plan by mutableStateOf<ScenePlan?>(null)
    var problem by mutableStateOf<String?>(null)
    var selected by mutableStateOf(Quality.DEFAULT)

    fun open(id: Long, title: String, preset: Quality) {
        target = id to title
        plan = null
        problem = null
        selected = preset
    }

    fun close() {
        target = null
        plan = null
        problem = null
    }
}

@Composable
fun rememberQualitySheetState() = remember { QualitySheetState() }

/** Confirms deleting a converted file (the downloaded item folder stays). */
@Composable
fun DeleteConvertedDialog(path: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        io.github.berusella.wesearch.ui.filters.DialogCard(Modifier.padding(horizontal = WeSpacing.section)) {
            io.github.berusella.wesearch.ui.filters.DialogTitle("Delete the converted file?")
            Text(
                "The downloaded wallpaper stays; you can convert it again. Wallpapers already imported into Wallpaper Engine are not affected.",
                style = WeType.body, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter),
            )
            Text(path, style = WeType.mono, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter))
            io.github.berusella.wesearch.ui.filters.DialogButtons(onCancel = onDismiss) {
                WeButton("Delete", onClick = onConfirm, kind = WeButtonKind.DANGER)
            }
        }
    }
}
