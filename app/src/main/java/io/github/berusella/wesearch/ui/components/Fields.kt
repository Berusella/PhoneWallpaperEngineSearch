package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

/**
 * A labelled text field in the design system (DESIGN.md `field`): the label above in body
 * text-2, a 44 dp surface-2 box with 16 sp text, an optional [trailing] control inside the box
 * and, when [error] is set, an exc outline and the message below (never colour alone).
 */
@Composable
fun WeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    error: String? = null,
    mono: Boolean = false,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    tag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = WeType.body, color = WeColors.text2, modifier = Modifier.clearAndSetSemantics { })
        // Paths (mono) wrap over up to three lines so the whole folder is visible.
        val style = (if (mono) WeType.mono.copy(fontSize = WeType.body.fontSize, lineHeight = WeType.body.lineHeight) else WeType.input)
            .copy(color = if (enabled) WeColors.text else WeColors.text2)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = !mono,
            maxLines = if (mono) 3 else 1,
            enabled = enabled,
            textStyle = style,
            cursorBrush = SolidColor(WeColors.accent),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WeSpacing.target)
                .semantics {
                    contentDescription = label
                    val problem = error
                    if (problem != null) this.error(problem)
                }
                .then(if (tag != null) Modifier.testTag(tag) else Modifier),
            decorationBox = { inner ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = WeSpacing.target)
                        .background(WeColors.surface2, WeShapes.control)
                        .then(if (error != null) Modifier.border(1.dp, WeColors.exc, WeShapes.control) else Modifier)
                        .padding(start = 12.dp, end = if (trailing == null) 12.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        if (value.isEmpty() && placeholder != null) Text(placeholder, style = style.copy(color = WeColors.text2), maxLines = 1)
                        inner()
                    }
                    trailing?.invoke()
                }
            },
        )
        if (error != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                androidx.compose.material3.Icon(
                    WeIcons.warning, contentDescription = null, tint = WeColors.exc,
                    modifier = Modifier.padding(top = 2.dp).size(14.dp),
                )
                Text(error, style = WeType.body, color = WeColors.exc, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** A two-state row: the design system's check box and a sentence; the whole row toggles. */
@Composable
fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = WeSpacing.target)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.row),
    ) {
        Box(Modifier.padding(top = 1.dp)) { StateBox(if (checked) TriState.INCLUDE else TriState.OFF, size = 18) }
        Text(text, style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f))
    }
}

/** A spinner and a short line for steps that wait on Steam. */
@Composable
fun BusyLine(text: String, modifier: Modifier = Modifier) {
    Row(modifier.heightIn(min = WeSpacing.target), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(color = WeColors.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(WeSpacing.row))
        Text(text, style = WeType.body, color = WeColors.text)
    }
}

/** A problem in one or two sentences: warn icon and the text, on the 10 % warn tint, no card or radius. */
@Composable
fun NoteBlock(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(WeColors.warnTint)
            .padding(horizontal = WeSpacing.row, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
        verticalAlignment = Alignment.Top,
    ) {
        androidx.compose.material3.Icon(WeIcons.warning, contentDescription = null, tint = WeColors.warn, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Text(text, style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f))
    }
}

/** A switch row (the filter sheet's look): sentence on the left, platform switch in the tokens' colours. */
@Composable
fun SwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = WeSpacing.target)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f).padding(end = WeSpacing.row))
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = null,
            colors = androidx.compose.material3.SwitchDefaults.colors(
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

/** One option of a single choice (call inside a `selectableGroup`). */
@Composable
fun RadioRow(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = WeSpacing.target)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.RadioButton(
            selected = selected,
            onClick = null,
            colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = WeColors.accent, unselectedColor = WeColors.control),
            modifier = Modifier.size(WeSpacing.target),
        )
        Text(text, style = if (selected) WeType.strong else WeType.body, color = if (selected) WeColors.accent else WeColors.text)
    }
}
