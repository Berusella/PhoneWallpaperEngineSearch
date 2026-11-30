package io.github.berusella.wesearch.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.components.RecordLineView
import io.github.berusella.wesearch.ui.components.WarningNote
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.images.Thumb
import io.github.berusella.wesearch.ui.images.Thumbnails
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem

/** Minimal item screen until the real Detail (stage 4): picture, title, record line, Open on Steam. */
@Composable
fun DetailPlaceholder(item: WorkshopItem, onBack: () -> Unit, onOpenSteam: (WorkshopItem) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(WeColors.bg)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        // The title shows once, in full, below the picture; the bar only carries Back.
        TopBar("", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(WeSpacing.section),
            verticalArrangement = Arrangement.spacedBy(WeSpacing.row),
        ) {
            Thumb(
                item.previewUrl, Thumbnails.DETAIL_SIZE,
                Modifier.fillMaxWidth().aspectRatio(1f).clip(WeShapes.control),
                contentDescription = "Preview",
            )
            Text(item.title.ifBlank { "Untitled" }, style = WeType.title, color = WeColors.text)
            RecordLineView(item, RecordLine.Density.FACTS, style = WeType.bodyNum)
            RecordLine.phoneWarning(item.type)?.let { WarningNote(it) }
            WeButton("Open on Steam", onClick = { onOpenSteam(item) }, kind = WeButtonKind.QUIET)
            Text(
                "Previews, details and the Download button come to this screen in a later version.",
                style = WeType.caption, color = WeColors.text2,
            )
        }
    }
}
