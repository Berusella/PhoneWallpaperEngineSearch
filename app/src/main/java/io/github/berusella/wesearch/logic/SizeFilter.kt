package io.github.berusella.wesearch.logic

import weworkshop.steam.WorkshopItem
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The Browse size limit ([FilterState.maxSizeMb]). Steam's `PublishedFile.QueryFiles` has no
 * size field, so the limit is applied here to every page as it arrives. Sizes use decimal
 * units like `RecordLine.formatBytes` (1 MB = 1,000,000 bytes), so "≤ 5 MB" agrees with the
 * sizes the tiles print. Items whose size Steam doesn't report (0) are kept.
 */
object SizeFilter {
    const val BYTES_PER_MB = 1_000_000L

    /** 1 KB: the smallest limit, and the precision of a limit (three decimals of MB). */
    const val MIN_MB = 0.001

    /** 1,000 GB: anything larger is a typo, not a limit. */
    const val MAX_MB = 1_000_000.0
    private const val DECIMALS = 3

    /** A stored limit made valid: rounded to whole KB, null when it is not a usable limit. */
    fun clean(mb: Double?): Double? {
        if (mb == null || mb.isNaN() || mb.isInfinite()) return null
        val r = BigDecimal.valueOf(mb).setScale(DECIMALS, RoundingMode.HALF_UP).toDouble()
        return r.takeIf { it >= MIN_MB && it <= MAX_MB }
    }

    fun maxBytes(maxMb: Double?): Long? = maxMb?.let { Math.round(it * BYTES_PER_MB) }

    /** Shown under [maxMb]: no limit, unknown size (0 or less), or at most the limit. */
    fun keeps(item: WorkshopItem, maxMb: Double?): Boolean {
        val max = maxBytes(maxMb) ?: return true
        return item.fileSize <= 0 || item.fileSize <= max
    }

    /** The number as the user would type it: 5.0 -> "5", 0.5 -> "0.5", 1500.0 -> "1500". */
    fun number(mb: Double): String = BigDecimal.valueOf(mb).stripTrailingZeros().toPlainString()

    /** "5 MB", "0.5 MB". */
    fun label(mb: Double): String = number(mb) + " MB"

    /** The active chip: "≤ 5 MB". */
    fun chipLabel(mb: Double): String = "≤ " + label(mb)

    sealed interface Parsed {
        data object Empty : Parsed
        data class Value(val mb: Double) : Parsed
        /** [message] says what is wrong, for the line under the field. */
        data class Invalid(val message: String) : Parsed
    }

    /**
     * The field's text: empty is no limit; a number above 0 with at most three decimals (a
     * comma works as the decimal point) is a limit; anything else gets a plain message.
     */
    fun parse(text: String): Parsed {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return Parsed.Empty
        if (t.startsWith("-")) return Parsed.Invalid("Enter a size above 0 MB.")
        if (!Regex("""\d*\.?\d*""").matches(t) || t == ".") return Parsed.Invalid("Enter a number of MB, like 5 or 0.5.")
        val v = t.toBigDecimalOrNull() ?: return Parsed.Invalid("Enter a number of MB, like 5 or 0.5.")
        if (v.signum() <= 0) return Parsed.Invalid("Enter a size above 0 MB.")
        if (v.stripTrailingZeros().scale() > DECIMALS) return Parsed.Invalid("Use at most three decimals (0.001 MB is 1 KB).")
        if (v > BigDecimal.valueOf(MAX_MB)) return Parsed.Invalid("Enter at most 1000000 MB.")
        return Parsed.Value(v.toDouble())
    }

    /** "12 larger items hidden" (null when nothing is hidden). */
    fun hiddenText(hidden: Int): String? = when {
        hidden <= 0 -> null
        hidden == 1 -> "1 larger item hidden"
        else -> "%,d larger items hidden".format(java.util.Locale.ROOT, hidden)
    }
}
