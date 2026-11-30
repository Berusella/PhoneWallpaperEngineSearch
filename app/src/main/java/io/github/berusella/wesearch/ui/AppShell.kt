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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

enum class Tab(val label: String) { BROWSE("Browse"), FAVORITES("Favorites"), DOWNLOADS("Downloads") }

/**
 * The tab screens with the bottom navigation: content under the status bar, the 52 dp nav
 * bar plus the navigation inset at the bottom. Edge to edge; dark only.
 */
@Composable
fun AppShell(tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxSize().background(WeColors.bg)) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) { content() }
        BottomNav(tab, onTab)
    }
}

@Composable
private fun BottomNav(tab: Tab, onTab: (Tab) -> Unit) {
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
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Selected: accent icon and label, label in 600 and a 2 dp bar on top (not colour alone). */
@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxHeight()
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected },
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
            Icon(icon, contentDescription = null, tint = if (selected) WeColors.accent else WeColors.text2, modifier = Modifier.size(22.dp))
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

/** Favorites tab until stage 4. */
@Composable
fun FavoritesPlaceholder() {
    Column(Modifier.fillMaxSize()) {
        TopBar("Favorites")
        PlaceholderText("Favorites arrive in a later version. Hearts on the tiles stay hidden until then.")
    }
}

/** Downloads tab until stage 5; the gear opens Settings. */
@Composable
fun DownloadsPlaceholder(onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar("Downloads", action = { BarIcon(WeIcons.settings, "Settings", onSettings) })
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PlaceholderText(
                "The download queue arrives in a later version. Until then, download one item by its ID under " +
                    "Settings, in the Developer section.",
            )
            WeButton("Open Settings", onClick = onSettings, kind = WeButtonKind.FILLED, modifier = Modifier.padding(horizontal = WeSpacing.section))
        }
    }
}

@Composable
private fun PlaceholderText(text: String) {
    Text(text, style = WeType.body, color = WeColors.text2, modifier = Modifier.padding(WeSpacing.section))
}
