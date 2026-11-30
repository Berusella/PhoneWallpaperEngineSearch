package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

/** What a download row shows: a queue job or a Downloaded entry. */
data class DownloadRowModel(
    val title: String,
    /** "Downloading", "Queued", "Complete", "Failed", ... */
    val state: String,
    val stateKind: StateKind,
    /** Size, date or progress figures after the state word, e.g. "41 MB of 248 MB". */
    val meta: List<String>,
    /** 0..1, or null for no bar (finished or not started). */
    val progress: Float?,
    val error: String? = null,
    val path: String? = null,
) {
    enum class StateKind { ACTIVE, DONE, PROBLEM, NEUTRAL }
}

/**
 * Downloads row: thumbnail, 2-line title, state line (icon + word, then figures), a thin
 * 3 dp progress bar, an error in warn, the path in monospace (wraps anywhere), text actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadRow(
    model: DownloadRowModel,
    modifier: Modifier = Modifier,
    image: @Composable BoxScope.() -> Unit = { ThumbPlaceholder(Modifier.matchParentSize()) },
    /** Notes, the path with Copy, the log: between the state lines and the actions. */
    extra: @Composable ColumnScope.() -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    val (color, icon) = when (model.stateKind) {
        DownloadRowModel.StateKind.ACTIVE -> WeColors.accent to WeIcons.download
        DownloadRowModel.StateKind.DONE -> WeColors.ok to WeIcons.downloadDone
        DownloadRowModel.StateKind.PROBLEM -> WeColors.warn to WeIcons.warning
        DownloadRowModel.StateKind.NEUTRAL -> WeColors.text2 to null
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = WeSpacing.row, end = WeSpacing.row, top = WeSpacing.row, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(WeSpacing.row),
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(WeShapes.control)
                    .background(WeColors.surface2),
                content = image,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(model.title, style = WeType.strong, color = WeColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StateWord(model.state, color, icon)
                    for (m in model.meta) Text(m, style = WeType.captionNum, color = WeColors.text2, maxLines = 1, softWrap = false)
                }
                model.progress?.let { ProgressBar(it) }
                model.error?.let { Text(it, style = WeType.body, color = WeColors.warn) }
                model.path?.let { Text(it, style = WeType.mono, color = WeColors.text2) }
                extra()
                Box(Modifier.offset(x = (-8).dp)) { actions() }
            }
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

@Composable
fun StateWord(word: String, color: Color, icon: ImageVector?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(word, style = WeType.captionNum.copy(fontWeight = WeType.strong.fontWeight), color = color, maxLines = 1, softWrap = false)
    }
}

/** Thin determinate bar: the fill is scaled, never resized. */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val f = fraction.coerceIn(0f, 1f)
    Box(
        modifier
            .padding(vertical = 4.dp)
            .fillMaxWidth()
            .height(3.dp)
            .background(WeColors.line)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .graphicsLayer {
                    scaleX = f
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .background(WeColors.accent),
        )
    }
}
