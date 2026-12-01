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

    const val THOUSANDS_MESSAGE = "For a thousand, type 1000 without a separator. For decimals, type 1 or 1.5."

    /** "1,000", "1.000", "12,500": a separator before exactly three digits after 1 to 3 digits. */
    private val AMBIGUOUS = Regex("""[1-9]\d{0,2}[.,]\d{3}""")

    /**
     * The field's text: empty is no limit; a number above 0 with at most three decimals (a
     * comma works as the decimal point) is a limit; anything else gets a plain message.
     *
     * A point or comma is always the decimal point, never a thousands separator. Because
     * "1,000" or "1.000" usually means a thousand, a separator followed by exactly three digits
     * after a whole part of 1 to 3 digits is refused with [THOUSANDS_MESSAGE] rather than read
     * as 1 MB (review D-L11). "0.125" and "1.25" are fine.
     */
    fun parse(text: String): Parsed {
        if (AMBIGUOUS.matches(text.trim())) return Parsed.Invalid(THOUSANDS_MESSAGE)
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

    /** What the size field shows ([text]) and the line under it ([problem], null for none). */
    data class Field(val text: String, val problem: String?)

    /**
     * The field for what the user [typed] (the field's own text) and the committed limit
     * [maxMb]. Typed text is shown as typed when it set the limit or is being corrected;
     * otherwise the limit is shown as [number] writes it, or nothing.
     *
     * Only typed text is judged. A limit the app writes out itself is never flagged: "1.125"
     * for a saved 1.125 MB limit is not a thousands separator (review 2C-L5). Typed by the
     * user, "1.125" (like "1,000" or "1.000") is still refused with [THOUSANDS_MESSAGE], since
     * the field can't tell it from 1125 written with a separator.
     */
    fun field(typed: String, maxMb: Double?): Field {
        val parsed = parse(typed)
        return when {
            parsed is Parsed.Value && parsed.mb == maxMb -> Field(typed, null) // the field set the value ("5.0" stays as typed)
            parsed is Parsed.Invalid -> Field(typed, parsed.message) // a wrong entry being corrected (the last good value stays)
            maxMb != null -> Field(number(maxMb), null) // from the committed filter or a preset
            else -> Field("", null) // empty, or an older entry undone by Clear all or Defaults
        }
    }

    /** "12 larger items hidden" (null when nothing is hidden). */
    fun hiddenText(hidden: Int): String? = when {
        hidden <= 0 -> null
        hidden == 1 -> "1 larger item hidden"
        else -> "%,d larger items hidden".format(java.util.Locale.ROOT, hidden)
    }
}
