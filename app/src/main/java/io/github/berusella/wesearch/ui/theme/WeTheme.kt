package io.github.berusella.wesearch.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

/** Maps the tokens onto a Material 3 dark scheme, so stock components pick them up too. */
@Composable
fun WeTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = WeColors.accent,
        onPrimary = WeColors.accentInk,
        primaryContainer = WeColors.accentWeak,
        onPrimaryContainer = WeColors.accent,
        secondary = WeColors.surface3,
        onSecondary = WeColors.text,
        background = WeColors.bg,
        onBackground = WeColors.text,
        surface = WeColors.bg,
        onSurface = WeColors.text,
        surfaceVariant = WeColors.surface2,
        onSurfaceVariant = WeColors.text2,
        surfaceContainerLowest = WeColors.bg,
        surfaceContainerLow = WeColors.surface,
        surfaceContainer = WeColors.surface,
        surfaceContainerHigh = WeColors.surface2,
        surfaceContainerHighest = WeColors.surface3,
        outline = WeColors.control,
        outlineVariant = WeColors.line,
        error = WeColors.exc,
        onError = WeColors.accentInk,
        scrim = WeColors.bg,
    )
    val type = Typography(
        titleLarge = WeType.display,
        titleMedium = WeType.title,
        bodyLarge = WeType.input,
        bodyMedium = WeType.body,
        bodySmall = WeType.caption,
        labelLarge = WeType.label,
        labelMedium = WeType.caption.copy(fontWeight = WeType.label.fontWeight),
        labelSmall = WeType.caption,
    )
    val shapes = Shapes(
        extraSmall = WeShapes.control,
        small = WeShapes.control,
        medium = WeShapes.control,
        large = RoundedCornerShape(6.dp),
        extraLarge = RoundedCornerShape(6.dp),
    )
    MaterialTheme(colorScheme = colors, typography = type, shapes = shapes) {
        // Text outside a Surface would otherwise default to black on the dark background.
        CompositionLocalProvider(LocalContentColor provides WeColors.text, content = content)
    }
}
