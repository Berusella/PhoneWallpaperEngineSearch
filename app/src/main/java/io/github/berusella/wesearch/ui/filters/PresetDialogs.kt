package io.github.berusella.wesearch.ui.filters

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.berusella.wesearch.logic.Preset
import io.github.berusella.wesearch.logic.Presets
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

/** The open preset dialog (save, rename, delete) as a platform dialog over the sheet. */
@Composable
fun PresetDialogs(ui: FilterSheetUiState, presets: List<Preset>, actions: FilterSheetActions) {
    if (ui.dialog == null) return
    Dialog(onDismissRequest = { ui.dialog = null }) {
        PresetDialogContent(ui, presets, actions)
    }
}

/**
 * The dialog's card: flat `surface` with a `line-strong` outline, 6 dp corners, title, one
 * line of text or a name field, Cancel and the action at the end. Save asks before it
 * replaces a preset with the same name; Rename refuses a name another preset already has;
 * Delete says it can't be undone.
 */
@Composable
fun PresetDialogContent(
    ui: FilterSheetUiState,
    presets: List<Preset>,
    actions: FilterSheetActions,
    modifier: Modifier = Modifier,
    /** Put the cursor in the name field (off in screenshots: a blinking cursor never settles). */
    autoFocus: Boolean = true,
) {
    val close = { ui.dialog = null }
    when (val d = ui.dialog) {
        null -> Unit
        PresetDialog.Save -> {
            val existing = Presets.find(presets, ui.dialogText)
            val full = Presets.isFullFor(presets, ui.dialogText)
            NameDialog(
                title = "Save preset",
                text = ui.dialogText,
                onText = { ui.dialogText = it },
                note = when {
                    existing != null -> "A preset named “${existing.name}” exists. Saving replaces it."
                    full -> "${Presets.MAX_PRESETS} presets is the limit. Delete one first, or type the name of one to replace it."
                    else -> null
                },
                noteWarn = existing != null || full,
                confirm = if (existing != null) "Replace" else "Save",
                enabled = Presets.cleanName(ui.dialogText).isNotEmpty() && !full,
                onConfirm = {
                    actions.onSavePreset(ui.dialogText)
                    close()
                },
                onCancel = close,
                modifier = modifier,
                autoFocus = autoFocus,
            )
        }
        is PresetDialog.Rename -> {
            val clash = Presets.find(presets, ui.dialogText)?.takeIf { it.id != d.id }
            NameDialog(
                title = "Rename preset",
                text = ui.dialogText,
                onText = { ui.dialogText = it },
                note = clash?.let { "Another preset is already called “${it.name}”." },
                noteWarn = clash != null,
                confirm = "Rename",
                enabled = Presets.cleanName(ui.dialogText).isNotEmpty() && clash == null,
                onConfirm = {
                    actions.onRenamePreset(d.id, ui.dialogText)
                    close()
                },
                onCancel = close,
                modifier = modifier,
                autoFocus = autoFocus,
            )
        }
        is PresetDialog.Delete -> {
            val p = presets.firstOrNull { it.id == d.id }
            DialogCard(modifier) {
                DialogTitle("Delete preset?")
                Text(
                    "“${p?.name ?: ""}” will be deleted. This can't be undone.",
                    style = WeType.body, color = WeColors.text2,
                )
                DialogButtons(onCancel = close) {
                    WeButton("Delete", onClick = {
                        actions.onDeletePreset(d.id)
                        close()
                    }, kind = WeButtonKind.DANGER)
                }
            }
        }
    }
}

@Composable
internal fun DialogCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Column(
        modifier
            .widthIn(max = 400.dp)
            .fillMaxWidth()
            .background(WeColors.surface, shape)
            .border(WeSpacing.hairline, WeColors.lineStrong, shape)
            .padding(start = WeSpacing.section, end = WeSpacing.gutter, top = WeSpacing.section, bottom = WeSpacing.gutter),
        verticalArrangement = Arrangement.spacedBy(WeSpacing.row),
    ) { content() }
}

@Composable
internal fun DialogTitle(text: String) {
    Text(text, style = WeType.title, color = WeColors.text, modifier = Modifier.padding(end = WeSpacing.gutter).semantics { heading() })
}

@Composable
internal fun DialogButtons(onCancel: () -> Unit, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
        WeButton("Cancel", onClick = onCancel, kind = WeButtonKind.TEXT)
        action()
    }
}

@Composable
private fun NameDialog(
    title: String,
    text: String,
    onText: (String) -> Unit,
    note: String?,
    noteWarn: Boolean,
    confirm: String,
    enabled: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (!autoFocus) return@LaunchedEffect
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {
            // Not attached yet (tests); the user can tap the field.
        }
    }
    DialogCard(modifier) {
        DialogTitle(title)
        BasicTextField(
            value = text,
            onValueChange = { onText(it.take(Presets.MAX_NAME + 20)) },
            singleLine = true,
            textStyle = WeType.input.copy(color = WeColors.text),
            cursorBrush = SolidColor(WeColors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (enabled) onConfirm() }),
            modifier = Modifier
                .padding(end = WeSpacing.gutter)
                .fillMaxWidth()
                .height(WeSpacing.target)
                .focusRequester(focus)
                .semantics { contentDescription = "Preset name" },
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxSize().background(WeColors.surface2, WeShapes.control).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) Text("Name", style = WeType.input, color = WeColors.text2, maxLines = 1)
                    inner()
                }
            },
        )
        if (note != null) {
            Text(note, style = WeType.caption, color = if (noteWarn) WeColors.warn else WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter))
        } else {
            Text(
                "Keeps tags, Combine, file size, sort and search text. Up to ${Presets.MAX_NAME} characters.",
                style = WeType.caption, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter),
            )
        }
        DialogButtons(onCancel = onCancel) {
            WeButton(confirm, onClick = onConfirm, kind = WeButtonKind.PRIMARY, enabled = enabled)
        }
    }
}
