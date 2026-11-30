package io.github.berusella.wesearch.logic

import weworkshop.steam.WorkshopItem

/**
 * The Browse size limit ([FilterState.maxSizeMb]). Steam's `PublishedFile.QueryFiles` has no
 * size field, so the limit is applied here to every page as it arrives. Sizes use decimal
 * units like `RecordLine.formatBytes` (1 MB = 1,000,000 bytes), so "≤ 250 MB" agrees with the
 * sizes the tiles print. Items whose size Steam doesn't report (0) are kept.
 */
object SizeFilter {
    const val BYTES_PER_MB = 1_000_000L
    const val MIN_MB = 1

    /** 1,000 GB: anything larger is a typo, not a limit. */
    const val MAX_MB = 1_000_000

    /** The sheet's choices besides Any and the custom field. */
    val CHOICES = listOf(50, 100, 250, 500, 1000)

    fun maxBytes(maxMb: Int?): Long? = maxMb?.let { it * BYTES_PER_MB }

    /** Shown under [maxMb]: no limit, unknown size (0 or less), or at most the limit. */
    fun keeps(item: WorkshopItem, maxMb: Int?): Boolean {
        val max = maxBytes(maxMb) ?: return true
        return item.fileSize <= 0 || item.fileSize <= max
    }

    /** "250 MB", "1 GB", "1.5 GB", "1234 MB". */
    fun label(mb: Int): String = when {
        mb >= 1000 && mb % 1000 == 0 -> "${mb / 1000} GB"
        mb >= 1000 && mb % 100 == 0 -> "${mb / 1000}.${(mb % 1000) / 100} GB"
        else -> "$mb MB"
    }

    /** The active chip: "≤ 250 MB". */
    fun chipLabel(mb: Int): String = "≤ " + label(mb)

    /** The custom field's text as a limit: digits only, [MIN_MB]..[MAX_MB]; anything else is null. */
    fun parseCustom(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 7 || !t.all { it in '0'..'9' }) return null
        return t.toInt().takeIf { it in MIN_MB..MAX_MB }
    }

    /** "12 larger items hidden" (null when nothing is hidden). */
    fun hiddenText(hidden: Int): String? = when {
        hidden <= 0 -> null
        hidden == 1 -> "1 larger item hidden"
        else -> "%,d larger items hidden".format(java.util.Locale.ROOT, hidden)
    }
}
