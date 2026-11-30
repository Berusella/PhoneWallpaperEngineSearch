package io.github.berusella.wesearch.logic

/** "Add by ID": what the user may paste. */
object WorkshopIds {
    private val DIGITS = Regex("^[0-9]{1,20}$")
    private val STEAM_URL = Regex(
        "^(?:https?://)?(?:www\\.)?steamcommunity\\.com/(?:sharedfiles|workshop)/filedetails/?\\?(?:[^#]*&)?id=([0-9]{1,20})(?:[&#].*)?$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A Workshop item id from a plain number or a steamcommunity.com "filedetails" link
     * (`https://steamcommunity.com/sharedfiles/filedetails/?id=123`, also `/workshop/` and with
     * other query parameters). Anything else, zero, or a number above Long.MAX_VALUE gives null.
     */
    fun parse(text: String): Long? {
        val t = text.trim()
        val digits = if (DIGITS.matches(t)) t else STEAM_URL.matchEntire(t)?.groupValues?.get(1) ?: return null
        return digits.toLongOrNull()?.takeIf { it > 0 }
    }
}
