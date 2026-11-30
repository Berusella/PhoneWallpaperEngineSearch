package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem

/** Flat placeholder for a picture that hasn't loaded (no shimmer). [color] lets fake data vary it. */
@Composable
fun ThumbPlaceholder(modifier: Modifier = Modifier, color: Color = WeColors.surface2) {
    Box(modifier.background(color))
}

/**
 * Grid tile: square picture, title (1 line in the 3-column grid, 2 in the 2-column one) and
 * record line. Overlays: the heart (top right, 44 dp target) and the Downloaded mark.
 */
@Composable
fun WorkshopTile(
    item: WorkshopItem,
    density: RecordLine.Density,
    favorite: Boolean,
    downloaded: Boolean,
    onClick: () -> Unit,
    /** Null hides the heart (favorites are not wired yet in Browse). */
    onFavorite: (() -> Unit)?,
    modifier: Modifier = Modifier,
    image: @Composable BoxScope.() -> Unit = { ThumbPlaceholder(Modifier.matchParentSize()) },
) {
    Column(modifier.clip(WeShapes.control).clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(WeShapes.control)
                .background(WeColors.surface2),
        ) {
            image()
            if (onFavorite != null) HeartButton(favorite, onFavorite, Modifier.align(Alignment.TopEnd))
            if (downloaded) DownloadedMark(withWord = density != RecordLine.Density.G3, modifier = Modifier.align(Alignment.BottomStart))
        }
        Column(
            Modifier.padding(start = 2.dp, end = 2.dp, top = 5.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            val oneLine = density == RecordLine.Density.G3
            // A CJK title falls back to a font with taller metrics and grows its line by about
            // 2 dp; in the 3-column grid the box is pinned to one line so record lines align.
            val lineHeight = with(LocalDensity.current) { WeType.tileTitle.lineHeight.toDp() }
            Text(
                text = item.title.ifBlank { "Untitled" },
                style = WeType.tileTitle,
                color = WeColors.text,
                maxLines = if (oneLine) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = if (oneLine) Modifier.height(lineHeight).wrapContentHeight(Alignment.CenterVertically, unbounded = true) else Modifier,
            )
            RecordLineView(item, density)
        }
    }
}

/**
 * List layout row: 64 dp picture, 2-line title, record line (type, resolution, size, subs,
 * rating; wraps whole tokens), heart at the end; hairline below. A null [onFavorite] hides
 * the heart and gives its room to the text.
 */
@Composable
fun WorkshopListRow(
    item: WorkshopItem,
    favorite: Boolean,
    downloaded: Boolean,
    onClick: () -> Unit,
    onFavorite: (() -> Unit)?,
    modifier: Modifier = Modifier,
    image: @Composable BoxScope.() -> Unit = { ThumbPlaceholder(Modifier.matchParentSize()) },
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 80.dp)
                .clickable(onClick = onClick)
                .padding(start = WeSpacing.row, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(WeShapes.control)
                    .background(WeColors.surface2),
            ) {
                image()
                if (downloaded) DownloadedMark(withWord = false, modifier = Modifier.align(Alignment.BottomStart))
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = WeSpacing.row, end = if (onFavorite == null) WeSpacing.row else 0.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title.ifBlank { "Untitled" },
                    style = WeType.tileTitle,
                    color = WeColors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                RecordLineView(item, RecordLine.Density.LIST)
            }
            if (onFavorite != null) HeartButton(favorite, onFavorite, plain = true)
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

/**
 * Favorite toggle with a 44 dp target. On a picture ([plain] = false) a small dark square
 * keeps it visible; the outline vs filled shape carries the state, not colour.
 */
@Composable
fun HeartButton(favorite: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, plain: Boolean = false) {
    Box(
        modifier
            .size(WeSpacing.target)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .semantics { stateDescription = if (favorite) "In favorites" else "Not in favorites" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (plain) 28.dp else 24.dp)
                .then(if (plain) Modifier else Modifier.background(WeColors.scrim, WeShapes.control)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (favorite) WeIcons.heart else WeIcons.heartOutline,
                contentDescription = "Favorite",
                tint = if (plain && !favorite) WeColors.text2 else WeColors.fav,
                modifier = Modifier.size(if (plain) 20.dp else 16.dp),
            )
        }
    }
}

/** "Downloaded" mark on a picture: check icon, plus the word where there is room. */
@Composable
fun DownloadedMark(withWord: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(4.dp)
            .background(WeColors.scrim, WeShapes.tinyMark)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(WeIcons.check, contentDescription = if (withWord) null else "Downloaded", tint = WeColors.ok, modifier = Modifier.size(14.dp))
        if (withWord) Text("Downloaded", style = WeType.caption, color = WeColors.ok)
    }
}
