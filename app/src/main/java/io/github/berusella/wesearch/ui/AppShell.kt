package io.github.berusella.wesearch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.components.AppBanner
import io.github.berusella.wesearch.logic.BannerTab
import io.github.berusella.wesearch.logic.GlobalBanner
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

enum class Tab(val label: String) { BROWSE("Browse"), FAVORITES("Favorites"), DOWNLOADS("Downloads") }

fun tabTag(t: Tab) = "tab-" + t.name.lowercase()

/**
 * The tab screens with the bottom navigation, and the app-wide banner on top when there is one: content under the status bar, the 52 dp nav
 * bar plus the navigation inset at the bottom. Edge to edge; dark only.
 */
@Composable
fun AppShell(
    tab: Tab,
    onTab: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    downloadsBadge: Int = 0,
    /** The app-wide banner (offline, sign-in expired), above the tab's own content. */
    banner: GlobalBanner? = null,
    onBannerAction: (GlobalBanner) -> Unit = {},
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxSize().background(WeColors.bg)) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            if (banner != null) {
                val bt = when (tab) {
                    Tab.BROWSE -> BannerTab.BROWSE
                    Tab.FAVORITES -> BannerTab.FAVORITES
                    Tab.DOWNLOADS -> BannerTab.DOWNLOADS
                }
                AppBanner(banner, bt, onAction = { onBannerAction(banner) })
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
        BottomNav(tab, onTab, downloadsBadge)
    }
}

@Composable
private fun BottomNav(tab: Tab, onTab: (Tab) -> Unit, downloadsBadge: Int) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(WeColors.surface)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        Row(Modifier.fillMaxWidth().height(WeSpacing.navHeight - WeSpacing.hairline)) {
            for (t in Tab.entries) {
                NavItem(
                    label = t.label,
                    icon = when (t) {
                        Tab.BROWSE -> WeIcons.grid
                        Tab.FAVORITES -> WeIcons.heartOutline
                        Tab.DOWNLOADS -> WeIcons.download
                    },
                    selected = t == tab,
                    onClick = { onTab(t) },
                    badge = if (t == Tab.DOWNLOADS) downloadsBadge else 0,
                    modifier = Modifier.weight(1f).testTag(tabTag(t)),
                )
            }
        }
    }
}

/**
 * Selected: accent icon and label, label in 600 and a 2 dp bar on top (not colour alone).
 * [badge] > 0: a small count on the icon (downloads queued or running).
 */
@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, badge: Int = 0) {
    Box(
        modifier
            .fillMaxHeight()
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                this.selected = selected
                if (badge > 0) stateDescription = "$badge active"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .width(32.dp)
                    .height(2.dp)
                    .background(WeColors.accent),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box {
                Icon(icon, contentDescription = null, tint = if (selected) WeColors.accent else WeColors.text2, modifier = Modifier.size(22.dp))
                if (badge > 0) {
                    Text(
                        if (badge > 99) "99+" else badge.toString(),
                        style = WeType.captionNum.copy(fontWeight = WeType.strong.fontWeight, fontSize = 11.sp, lineHeight = 14.sp),
                        color = WeColors.accentInk,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 10.dp, y = (-4).dp)
                            .background(WeColors.accent, WeShapes.mark)
                            .defaultMinSize(minWidth = 16.dp)
                            .padding(horizontal = 3.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Text(
                label,
                style = if (selected) WeType.caption.copy(fontWeight = WeType.strong.fontWeight) else WeType.caption,
                color = if (selected) WeColors.accent else WeColors.text2,
                maxLines = 1,
            )
        }
    }
}

/** A screen title row: optional back arrow, title, optional end action. 52 dp, hairline below. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().background(WeColors.bg)) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(start = if (onBack == null) WeSpacing.section else 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                Box(
                    Modifier
                        .size(WeSpacing.target)
                        .clickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = "Back" },
                    contentAlignment = Alignment.Center,
                ) { Icon(WeIcons.back, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(22.dp)) }
                Spacer(Modifier.width(4.dp))
            }
            Text(title, style = WeType.title, color = WeColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            action?.invoke()
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

/** 44 dp icon button for top bars. */
@Composable
fun BarIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(WeSpacing.target)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(22.dp)) }
}

