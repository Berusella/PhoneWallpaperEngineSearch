package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem

/**
 * The record line: type, resolution, size, subscribers, rating, in that order. Tokens wrap
 * whole, so a number is never split; Web/Application types are boxed in the warn colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordLineView(
    item: WorkshopItem,
    density: RecordLine.Density,
    modifier: Modifier = Modifier,
    style: TextStyle = WeType.captionNum,
) {
    val tokens = remember(item, density) { RecordLine.tokens(item, density) }
    val spoken = remember(tokens) { spokenRecordLine(tokens) }
    FlowRow(
        modifier = modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (t in tokens) {
            val color = when {
                t.warn -> WeColors.warn
                t.kind == RecordLine.Kind.TYPE -> WeColors.text
                else -> WeColors.text2
            }
            Text(
                text = t.text,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = if (t.warn) Modifier.border(1.dp, WeColors.warn, WeShapes.tinyMark).padding(horizontal = 3.dp) else Modifier,
            )
        }
    }
}

/** What a screen reader says for a record line: "Web, probably not usable on Android, 2560×1440, 3.4 MB, 950 subs, rating 97%". */
fun spokenRecordLine(tokens: List<RecordLine.Token>): String = tokens.joinToString(", ") { t ->
    when {
        t.warn -> "${t.text}, probably not usable on Android"
        t.kind == RecordLine.Kind.RATING -> "rating ${t.text}"
        else -> t.text
    }
}
