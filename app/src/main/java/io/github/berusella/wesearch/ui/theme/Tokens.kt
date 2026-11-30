package io.github.berusella.wesearch.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Colour tokens from we-browser's DESIGN.md. Dark only. Neutrals plus one accent; every state
 * also has a shape or a word, never colour alone.
 */
object WeColors {
    val bg = Color(0xFF111214)
    val surface = Color(0xFF18191C)
    val surface2 = Color(0xFF212327)
    val surface3 = Color(0xFF2B2D32)
    /** Hairlines. */
    val line = Color(0xFF2C2E33)
    /** Decorative outlines only (chip faces, tag buttons, handles): 2:1, not for controls. */
    val lineStrong = Color(0xFF44474D)
    /** Boundary of anything the user operates (checkbox, toggle box): 3.1:1 or more on every surface. */
    val control = Color(0xFF6B6E75)
    val text = Color(0xFFE6E6E3)
    /** Metadata: 7:1 on bg. Never on surface3. */
    val text2 = Color(0xFFA6A8AC)
    /** Selection, inclusion, the primary action. Nothing else. */
    val accent = Color(0xFF8AB4F8)
    val accentInk = Color(0xFF0C1A33)
    val accentWeak = Color(0x248AB4F8) // 14 %
    /** Exclusion and destructive text actions. */
    val exc = Color(0xFFF2958C)
    val excTint = Color(0x1FF2958C) // 12 %
    /** The filled heart: neutral, so a favorite never reads as destructive. */
    val fav = text
    val warn = Color(0xFFE9C46A)
    val warnTint = Color(0x1AE9C46A) // 10 %
    val ok = Color(0xFF81C995)
    /** Labels over thumbnails. */
    val scrim = Color(0xC7111214)
}

/**
 * Type tokens: one family (the system sans), four sizes (12, 14, 16, 20 sp), weights 400,
 * 500 and 600. Numbers in records and counts use tabular figures. Sentence case, no
 * letter-spacing.
 */
object WeType {
    private val sans = FontFamily.Default
    private const val TNUM = "tnum"

    /**
     * Every line box is exactly the line height, centred, whatever font draws it. Without
     * this a CJK title (fallback font, taller metrics) sits lower than a Latin one in the
     * same row of tiles.
     */
    private val fixedLines = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None)

    /** Record lines, captions, counts. */
    val caption = TextStyle(fontFamily = sans, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal, lineHeightStyle = fixedLines)
    val captionNum = caption.copy(fontFeatureSettings = TNUM)
    /** Body text and controls. */
    val body = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, lineHeightStyle = fixedLines)
    val bodyNum = body.copy(fontFeatureSettings = TNUM)
    /** Tile titles and buttons. */
    val label = body.copy(fontWeight = FontWeight.Medium)
    val tileTitle = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, lineHeightStyle = fixedLines)
    /** Download rows and the selected state. */
    val strong = body.copy(fontWeight = FontWeight.SemiBold)
    /** View and sheet titles, every input. */
    val title = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val input = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    /** First-run heading only. */
    val display = TextStyle(fontFamily = sans, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    /** Paths, commands and logs. */
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal)
}

/** 4 dp on every control and thumbnail, 6 dp on the top corners of sheets, 2-3 dp on tiny marks. */
object WeShapes {
    val control = RoundedCornerShape(4.dp)
    val sheet = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
    val mark = RoundedCornerShape(3.dp)
    val tinyMark = RoundedCornerShape(2.dp)
}

object WeSpacing {
    val gutter = 8.dp
    val row = 12.dp
    val section = 16.dp
    /** Minimum touch target. */
    val target = 44.dp
    /** The outlined face drawn inside a 44 dp chip-like control. */
    val chipFace = 30.dp
    val navHeight = 52.dp
    val hairline = 1.dp
}
