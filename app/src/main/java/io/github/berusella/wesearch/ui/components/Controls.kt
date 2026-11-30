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
import androidx.compose.ui.semantics.Role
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
 * Filter-sheet tag row: box (empty / accent with check / red with a bar), name, Workshop
 * count. The name wraps and is never cut; the count stays on one line.
 */
@Composable
fun TriStateTagRow(name: String, count: Long?, state: TriState, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val words = when (state) {
        TriState.OFF -> "Off"
        TriState.INCLUDE -> "Included"
        TriState.EXCLUDE -> "Excluded"
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = WeSpacing.target)
            .clip(WeShapes.control)
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .semantics { stateDescription = words }
            // 12 + 20 (one body line) + 12 = 44 dp. Box and count sit on the first line, so a
            // wrapped name (long resolution tags, large text) doesn't pull them to the middle.
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.padding(top = 1.dp)) { StateBox(state, size = 18) }
        Text(
            text = name,
            style = if (state == TriState.INCLUDE) WeType.strong else WeType.body,
            color = when (state) {
                TriState.OFF -> if (enabled) WeColors.text else WeColors.text2
                TriState.INCLUDE -> WeColors.accent
                TriState.EXCLUDE -> WeColors.exc
            },
            textDecoration = if (state == TriState.EXCLUDE) TextDecoration.LineThrough else null,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                RecordLine.compactNumber(count), style = WeType.captionNum, color = WeColors.text2, maxLines = 1, softWrap = false,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** The tri-state box, also used (two states) inside quick toggles. [size] in dp. */
@Composable
fun StateBox(state: TriState, size: Int) {
    val shape = if (size >= 18) WeShapes.mark else WeShapes.tinyMark
    val base = Modifier
        .size(size.dp)
        .clip(shape)
    when (state) {
        TriState.OFF -> Box(base.border(1.5.dp, WeColors.control, shape))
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
    content: @Composable RowScope.() -> Unit,
) {
    Box(
        modifier
            .height(WeSpacing.target)
            .clip(WeShapes.control)
            .clickable(role = role, onClick = onClick)
            .then(if (state != null) Modifier.semantics { stateDescription = state } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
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
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
 * and a struck label. Tapping removes it; the × says so.
 */
@Composable
fun ActiveChip(label: String, excluded: Boolean, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    ChipFace(
        onClick = onRemove,
        modifier = modifier,
        outline = if (excluded) WeColors.exc else WeColors.accent,
        dashed = excluded,
    ) {
        Text(
            if (excluded) "−" else "+",
            style = WeType.body.copy(fontWeight = FontWeight.Bold),
            color = if (excluded) WeColors.exc else WeColors.accent,
        )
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
) {
    val (bg, fg) = when (kind) {
        WeButtonKind.PRIMARY -> WeColors.accent to WeColors.accentInk
        WeButtonKind.FILLED -> WeColors.surface3 to WeColors.text
        WeButtonKind.QUIET, WeButtonKind.TEXT -> Color.Transparent to WeColors.text
        WeButtonKind.DANGER -> Color.Transparent to WeColors.exc
    }
    val textual = kind == WeButtonKind.TEXT || kind == WeButtonKind.DANGER
    Box(
        modifier
            .defaultMinSize(minWidth = WeSpacing.target, minHeight = WeSpacing.target)
            .clip(WeShapes.control)
            .background(if (enabled) bg else bg.copy(alpha = bg.alpha * 0.45f))
            .then(if (kind == WeButtonKind.QUIET) Modifier.border(1.dp, WeColors.lineStrong, WeShapes.control) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (textual) 8.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = if (kind == WeButtonKind.PRIMARY) WeType.strong else WeType.label,
            color = if (enabled) fg else fg.copy(alpha = 0.45f),
            textAlign = TextAlign.Center,
        )
    }
}

/** Warning note: warn icon plus text in the warn colour (Web/Application, above 1080p, decoder limits). */
@Composable
fun WarningNote(text: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(WeIcons.warning, contentDescription = "Warning", tint = WeColors.warn, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Text(text, style = WeType.body, color = WeColors.warn, modifier = Modifier.weight(1f))
    }
}
