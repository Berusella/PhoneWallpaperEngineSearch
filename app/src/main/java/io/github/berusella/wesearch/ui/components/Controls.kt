package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine

/** A filter tag's state: tapping cycles Off -> Include -> Exclude -> Off. */
enum class TriState { OFF, INCLUDE, EXCLUDE }

/**
 * Filter-sheet tag row: box (empty / accent with check / red with a bar), then the name with
 * its Workshop count after it. Name and count wrap together and are never cut; a
 * non-breaking space keeps the count with the last word, so "Ultrawide Standard Definition"
 * takes two lines in a 160 dp column, not three. State is also spoken ("Included").
 */
@Composable
fun TriStateTagRow(name: String, count: Long?, state: TriState, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val words = when (state) {
        TriState.OFF -> "Off"
        TriState.INCLUDE -> "Included"
        TriState.EXCLUDE -> "Excluded"
    }
    val next = when (state) {
        TriState.OFF -> "include"
        TriState.INCLUDE -> "exclude"
        TriState.EXCLUDE -> "turn off"
    }
    val nameColor = when (state) {
        TriState.OFF -> if (enabled) WeColors.text else WeColors.text2
        TriState.INCLUDE -> WeColors.accent
        TriState.EXCLUDE -> WeColors.exc
    }
    val text = buildAnnotatedString {
        withStyle(
            SpanStyle(
                color = nameColor,
                fontWeight = if (state == TriState.INCLUDE) FontWeight.SemiBold else FontWeight.Normal,
                textDecoration = if (state == TriState.EXCLUDE) TextDecoration.LineThrough else null,
            ),
        ) { append(name) }
        if (count != null) {
            append("\u00A0\u00A0")
            withStyle(SpanStyle(color = WeColors.text2, fontSize = WeType.caption.fontSize, fontFeatureSettings = "tnum")) {
                append(RecordLine.compactNumber(count))
            }
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = WeSpacing.target)
            .clip(WeShapes.control)
            .clickable(enabled = enabled, role = Role.Checkbox, onClickLabel = next, onClick = onClick)
            .semantics(mergeDescendants = true) {
                stateDescription = words
                contentDescription = if (count != null) "$name, ${RecordLine.compactNumber(count)} items" else name
            }
            // 12 + 20 (one body line) + 12 = 44 dp. The box sits on the first line, so a
            // wrapped name (long resolution tags, large text) doesn't pull it to the middle.
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.padding(top = 1.dp)) { StateBox(state, size = 18, enabled = enabled) }
        Text(text = text, style = WeType.body, modifier = Modifier.weight(1f).clearAndSetSemantics { })
    }
}

/** The tri-state box, also used (two states) inside quick toggles. [size] in dp. */
@Composable
fun StateBox(state: TriState, size: Int, enabled: Boolean = true) {
    val shape = if (size >= 18) WeShapes.mark else WeShapes.tinyMark
    val base = Modifier
        .size(size.dp)
        .clip(shape)
    when (state) {
        // A disabled box is drawn in the decorative line colour, so it doesn't read as operable.
        TriState.OFF -> Box(base.border(1.5.dp, if (enabled) WeColors.control else WeColors.lineStrong, shape))
        TriState.INCLUDE -> Box(base.background(WeColors.accent), contentAlignment = Alignment.Center) {
            Icon(WeIcons.check, contentDescription = null, tint = WeColors.accentInk, modifier = Modifier.size((size - 4).dp))
        }
        TriState.EXCLUDE -> Box(base.border(1.5.dp, WeColors.exc, shape), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(width = (size - 8).dp, height = 2.dp)
                    .background(WeColors.exc),
            )
        }
    }
}

/** Inner padding of a chip face and the gap between its parts (the bar's width arithmetic uses them). */
val CHIP_PAD = 8.dp
val CHIP_GAP = 6.dp

/**
 * The 30 dp outlined face inside a 44 dp chip-like control (sort menu, quick toggles, active
 * chips, preset chips). [dashed] draws the exclusion outline.
 */
@Composable
private fun ChipFace(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outline: Color = WeColors.lineStrong,
    fill: Color = Color.Transparent,
    dashed: Boolean = false,
    role: Role = Role.Button,
    state: String? = null,
    /** Replaces what the face's texts would say (chips: "Excluded Anime. Remove"). */
    description: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Box(
        modifier
            .height(WeSpacing.target)
            .clip(WeShapes.control)
            .clickable(role = role, onClick = onClick)
            .then(if (state != null) Modifier.semantics { stateDescription = state } else Modifier)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .then(if (description != null) Modifier.clearAndSetSemantics { } else Modifier)
                .height(WeSpacing.chipFace)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    val r = CornerRadius(4.dp.toPx())
                    if (fill != Color.Transparent) drawRoundRect(fill, cornerRadius = r)
                    drawRoundRect(
                        color = outline,
                        topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                        cornerRadius = r,
                        style = Stroke(
                            width = stroke,
                            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null,
                        ),
                    )
                }
                .padding(horizontal = CHIP_PAD),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CHIP_GAP),
            content = content,
        )
    }
}

/** Quick toggle (Mobile, Portrait): box plus label; on = filled accent box, accent outline and label. */
@Composable
fun QuickToggle(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ChipFace(
        onClick = onClick,
        modifier = modifier,
        outline = if (on) WeColors.accent else WeColors.lineStrong,
        fill = if (on) WeColors.accentWeak else Color.Transparent,
        role = Role.Checkbox,
        state = if (on) "On" else "Off",
    ) {
        StateBox(if (on) TriState.INCLUDE else TriState.OFF, size = 14)
        Text(
            label,
            style = if (on) WeType.strong else WeType.body,
            color = if (on) WeColors.accent else WeColors.text,
            maxLines = 1,
        )
    }
}

/**
 * One option of a single choice shown as chips (the filter sheet's File size): selected = a
 * check, accent outline, weak accent fill and an accent 600 label (not colour alone).
 */
@Composable
fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ChipFace(
        onClick = onClick,
        modifier = modifier,
        outline = if (selected) WeColors.accent else WeColors.lineStrong,
        fill = if (selected) WeColors.accentWeak else Color.Transparent,
        role = Role.RadioButton,
        state = if (selected) "Selected" else "Not selected",
    ) {
        if (selected) Icon(WeIcons.check, contentDescription = null, tint = WeColors.accent, modifier = Modifier.size(16.dp))
        Text(
            label,
            style = if (selected) WeType.strong else WeType.body,
            color = if (selected) WeColors.accent else WeColors.text,
            maxLines = 1,
        )
    }
}

/** The sort menu's button: current choice plus a caret; the label ellipsizes at [maxLabelWidth]. */
@Composable
fun SortChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, maxLabelWidth: androidx.compose.ui.unit.Dp = 140.dp) {
    ChipFace(onClick = onClick, modifier = modifier, state = null) {
        Text(
            label,
            style = WeType.body,
            color = WeColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = maxLabelWidth),
        )
        Icon(WeIcons.dropDown, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(18.dp))
    }
}

/**
 * Active filter chip: included = accent outline and "+", excluded = dashed red outline, "−"
 * and a struck label. Tapping removes it; the × says so. Without [sign] (the size limit,
 * "≤ 250 MB") the label carries its own mark.
 */
@Composable
fun ActiveChip(
    label: String,
    excluded: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    sign: Boolean = true,
) {
    ChipFace(
        onClick = onRemove,
        modifier = modifier,
        outline = if (excluded) WeColors.exc else WeColors.accent,
        dashed = excluded,
        description = description ?: ((if (excluded) "Excluded " else "Included ") + label + ". Remove"),
    ) {
        if (sign) {
            Text(
                if (excluded) "−" else "+",
                style = WeType.body.copy(fontWeight = FontWeight.Bold),
                color = if (excluded) WeColors.exc else WeColors.accent,
            )
        }
        Text(
            label,
            style = WeType.body,
            color = if (excluded) WeColors.exc else WeColors.text,
            textDecoration = if (excluded) TextDecoration.LineThrough else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
        Icon(WeIcons.close, contentDescription = "Remove", tint = WeColors.text2, modifier = Modifier.size(14.dp))
    }
}

/** A chip that resets a setting (the Combine mode): neutral outline, label and ×. */
@Composable
fun ResetChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, description: String? = null) {
    ChipFace(onClick = onClick, modifier = modifier, description = description ?: "$label. Reset") {
        Text(label, style = WeType.body, color = WeColors.text, maxLines = 1)
        Icon(WeIcons.close, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(14.dp))
    }
}

/** A preset in the filter sheet's quick row: tap applies it. */
@Composable
fun PresetChip(name: String, onClick: () -> Unit, modifier: Modifier = Modifier, summary: String? = null) {
    ChipFace(onClick = onClick, modifier = modifier, description = "Apply preset $name" + (summary?.let { ", $it" } ?: "")) {
        Text(
            name, style = WeType.body, color = WeColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
    }
}

/**
 * The bar's Filters button: 44 dp, outlined like a quiet button. When tags differ from the
 * defaults it gets the accent outline and the number of changed tags; the untouched default
 * state stays neutral, so the button never looks permanently active.
 */
@Composable
fun FiltersButton(changed: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val on = changed > 0
    Row(
        modifier
            .height(WeSpacing.target)
            .clip(WeShapes.control)
            .border(1.dp, if (on) WeColors.accent else WeColors.lineStrong, WeShapes.control)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = if (on) "Filters, $changed changed from the defaults" else "Filters"
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Filters", style = WeType.label, color = if (on) WeColors.accent else WeColors.text, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
        if (on) {
            Box(
                Modifier
                    .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                    .background(WeColors.accent, WeShapes.mark)
                    .padding(horizontal = 4.dp)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                Text(changed.toString(), style = WeType.captionNum.copy(fontWeight = FontWeight.SemiBold), color = WeColors.accentInk, maxLines = 1)
            }
        }
    }
}

/** "Clear all" at the end of the chip strip: text only, accent, no outline. */
@Composable
fun ClearAllChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    ChipFace(onClick = onClick, modifier = modifier, outline = Color.Transparent) {
        Text("Clear all", style = WeType.strong, color = WeColors.accent, maxLines = 1)
    }
}

enum class WeButtonKind { PRIMARY, FILLED, QUIET, TEXT, DANGER }

/**
 * 44 dp buttons. PRIMARY is the single main action of a context, FILLED one-off actions,
 * QUIET an outlined secondary, TEXT repeated row actions, DANGER destructive text actions.
 */
@Composable
fun WeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: WeButtonKind = WeButtonKind.FILLED,
    enabled: Boolean = true,
    /** What a screen reader says instead of [text] ("Delete preset Phone"). */
    description: String? = null,
    /** An icon before the text, only where it carries meaning (the filled or outlined heart). */
    icon: ImageVector? = null,
    /** Overrides the text colour (accent for a toast's action). */
    textColor: Color? = null,
) {
    val (bg, fg0) = when (kind) {
        WeButtonKind.PRIMARY -> WeColors.accent to WeColors.accentInk
        WeButtonKind.FILLED -> WeColors.surface3 to WeColors.text
        WeButtonKind.QUIET, WeButtonKind.TEXT -> Color.Transparent to WeColors.text
        WeButtonKind.DANGER -> Color.Transparent to WeColors.exc
    }
    val fg = textColor ?: fg0
    val textual = kind == WeButtonKind.TEXT || kind == WeButtonKind.DANGER
    Box(
        modifier
            .defaultMinSize(minWidth = WeSpacing.target, minHeight = WeSpacing.target)
            .clip(WeShapes.control)
            .background(if (enabled) bg else bg.copy(alpha = bg.alpha * 0.45f))
            .then(if (kind == WeButtonKind.QUIET) Modifier.border(1.dp, WeColors.lineStrong, WeShapes.control) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = if (textual) 8.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = if (enabled) fg else fg.copy(alpha = 0.45f), modifier = Modifier.size(18.dp))
            }
            Text(
                text,
                style = if (kind == WeButtonKind.PRIMARY) WeType.strong else WeType.label,
                color = if (enabled) fg else fg.copy(alpha = 0.45f),
                textAlign = TextAlign.Center,
                modifier = if (description != null) Modifier.clearAndSetSemantics { } else Modifier,
            )
        }
    }
}

/** Warning note: warn icon plus text in the warn colour (Web/Application, above 1080p, decoder limits); [lead] in bold. */
@Composable
fun WarningNote(text: String, modifier: Modifier = Modifier, lead: String? = null) {
    Row(modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(WeIcons.warning, contentDescription = "Warning", tint = WeColors.warn, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        val body = if (lead == null) {
            androidx.compose.ui.text.AnnotatedString(text)
        } else {
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(lead) }
                append(" ")
                append(text)
            }
        }
        Text(body, style = WeType.body, color = WeColors.warn, modifier = Modifier.weight(1f))
    }
}
