package io.github.berusella.wesearch.download

import java.io.File
import java.text.NumberFormat
import java.util.Locale

/** Where Workshop items go, and the small parsing and formatting around that. */
object WorkshopPaths {
    const val WALLPAPER_ENGINE_APP_ID = 431960
    const val FOLDER = "WE-Workshop"
    const val DEFAULT_ITEM_ID = "2717470446"

    /** A Workshop id is a positive 64-bit number; accepts surrounding spaces only. */
    fun parseItemId(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 20 || !t.all { it in '0'..'9' }) return null
        return t.toLongOrNull()?.takeIf { it > 0 }
    }

    /** `<Download>/WE-Workshop` */
    fun rootDir(downloads: File): File = File(downloads, FOLDER)

    /** `<Download>/WE-Workshop/<id>` */
    fun itemDir(downloads: File, itemId: Long): File {
        require(itemId > 0) { "item id must be positive" }
        return File(rootDir(downloads), itemId.toString())
    }

    /** "10.0 MB (10,534,712 bytes)" */
    fun describeSize(bytes: Long): String {
        val exact = NumberFormat.getIntegerInstance(Locale.US).format(bytes)
        val mb = String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        return "$mb ($exact bytes)"
    }
}
