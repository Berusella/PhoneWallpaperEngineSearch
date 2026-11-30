package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.BannerTab
import io.github.berusella.wesearch.logic.Banners
import io.github.berusella.wesearch.logic.GlobalBanner
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

fun appBannerTag(b: GlobalBanner) = "app-banner-" + b.name.lowercase()

/**
 * The one app-wide line above a tab's content (DESIGN.md: full-width warn tint, no radius, no
 * card): offline, Steam unreachable, or the saved login expired. One sentence and one action.
 */
@Composable
fun AppBanner(banner: GlobalBanner, tab: BannerTab, onAction: () -> Unit, modifier: Modifier = Modifier) {
    val copy = Banners.copy(banner, tab)
    Row(
        modifier
            .fillMaxWidth()
            .background(WeColors.bg)
            .background(WeColors.warnTint)
            .padding(start = WeSpacing.row, end = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            // One tag per node (a second testTag on the same node would be ignored).
            .testTag(appBannerTag(banner)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) {
        Icon(
            if (banner == GlobalBanner.SIGN_IN_AGAIN) WeIcons.warning else WeIcons.cloudOff,
            contentDescription = null, tint = WeColors.warn, modifier = Modifier.size(18.dp),
        )
        Text(copy.text, style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        WeButton(copy.action, onClick = onAction, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
    }
}
