package io.github.berusella.wesearch.ui

import androidx.compose.ui.text.TextStyle
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

/**
 * Short names for the prototype screen ([MainScreen]). The tokens themselves live in
 * `ui.theme` (WeColors, WeType, WeShapes, WeSpacing); new code uses those directly.
 */
object We {
    val bg get() = WeColors.bg
    val surface get() = WeColors.surface
    val surface2 get() = WeColors.surface2
    val line get() = WeColors.line
    val lineStrong get() = WeColors.lineStrong
    val control get() = WeColors.control
    val text get() = WeColors.text
    val text2 get() = WeColors.text2
    val accent get() = WeColors.accent
    val accentInk get() = WeColors.accentInk
    val exc get() = WeColors.exc
    val warn get() = WeColors.warn
    val ok get() = WeColors.ok

    val gutter get() = WeSpacing.gutter
    val row get() = WeSpacing.row
    val section get() = WeSpacing.section
    val control44 get() = WeSpacing.target
    val radius get() = WeShapes.control

    val mono: TextStyle = WeType.mono.copy(color = WeColors.text2)
}
