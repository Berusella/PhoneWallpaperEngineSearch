package io.github.berusella.wesearch.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tokens from we-browser's DESIGN.md: graphite neutrals, one blue accent, 4px corners, hairlines. */
object We {
    val bg = Color(0xFF111214)
    val surface = Color(0xFF18191C)
    val surface2 = Color(0xFF212327)
    val line = Color(0xFF2C2E33)
    val lineStrong = Color(0xFF44474D)
    val control = Color(0xFF6B6E75)
    val text = Color(0xFFE6E6E3)
    val text2 = Color(0xFFA6A8AC)
    val accent = Color(0xFF8AB4F8)
    val accentInk = Color(0xFF0C1A33)
    val exc = Color(0xFFF2958C)
    val warn = Color(0xFFE9C46A)
    val ok = Color(0xFF81C995)

    val gutter = 8.dp
    val row = 12.dp
    val section = 16.dp
    val control44 = 44.dp
    val radius = RoundedCornerShape(4.dp)

    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, color = text2)
}

@Composable
fun WeTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = We.accent,
        onPrimary = We.accentInk,
        background = We.bg,
        onBackground = We.text,
        surface = We.bg,
        onSurface = We.text,
        surfaceVariant = We.surface2,
        onSurfaceVariant = We.text2,
        surfaceContainerLowest = We.bg,
        surfaceContainerLow = We.surface,
        surfaceContainer = We.surface,
        surfaceContainerHigh = We.surface2,
        surfaceContainerHighest = We.surface2,
        outline = We.control,
        outlineVariant = We.line,
        error = We.exc,
        onError = We.accentInk,
    )
    val sans = FontFamily.Default
    val type = Typography(
        titleLarge = TextStyle(fontFamily = sans, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = sans, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        labelMedium = TextStyle(fontFamily = sans, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    )
    val shapes = Shapes(
        extraSmall = We.radius,
        small = We.radius,
        medium = We.radius,
        large = RoundedCornerShape(6.dp),
        extraLarge = RoundedCornerShape(6.dp),
    )
    MaterialTheme(colorScheme = colors, typography = type, shapes = shapes, content = content)
}
