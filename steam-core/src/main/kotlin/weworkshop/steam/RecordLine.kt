package weworkshop.steam

import java.util.Locale
import kotlin.math.floor

/**
 * The record line: type, resolution, size, subscribers and rating as plain-text tokens in a
 * fixed order, the same wherever an item appears (tiles, list rows, detail facts, CLI output).
 * Ported from `recordLine` in we-browser's grid.js and the helpers in core.js (`WE.logic`).
 * Pure Kotlin, so the CLI and the app share it.
 */
object RecordLine {
    enum class Kind { TYPE, RESOLUTION, SIZE, SUBS, RATING }

    /** Which tokens a layout shows: the dense 3-column grid leaves out subscribers and rating. */
    enum class Density { G3, G2, LIST, FACTS }

    /** [warn]: the type is probably not usable on Android (Web, Application); drawn boxed in the warn colour. */
    data class Token(val kind: Kind, val text: String, val warn: Boolean = false)

    /** Fewer votes than this and the rating is not shown (core.js MIN_VOTES). */
    const val MIN_VOTES = 10

    fun tokens(item: WorkshopItem, density: Density = Density.G2): List<Token> {
        val out = mutableListOf<Token>()
        item.type?.let { out += Token(Kind.TYPE, typeLabel(it), warn = phoneWarning(it) != null) }
        resolutionLabel(item.tags).takeIf { it.isNotEmpty() }?.let { out += Token(Kind.RESOLUTION, it) }
        formatBytes(item.fileSize).takeIf { it.isNotEmpty() }?.let { out += Token(Kind.SIZE, it) }
        if (density != Density.G3) {
            out += Token(Kind.SUBS, compactNumber(item.subscriptions) + " subs")
            ratingText(item.score, item.votesUp, item.votesDown)?.let { out += Token(Kind.RATING, it) }
        }
        return out
    }

    /** One line of text, tokens joined by a middle dot (CLI and logs). */
    fun text(item: WorkshopItem, density: Density = Density.G2): String =
        tokens(item, density).joinToString(" · ") { if (it.warn) "[${it.text}]" else it.text }

    /** 950 -> "950", 12345 -> "12.3k", 1084019 -> "1.1M". */
    fun compactNumber(n: Long): String {
        fun fmt(v: Double, suffix: String): String {
            val r = jsRound(v * 10) / 10.0
            val s = if (r >= 100) jsRound(v).toLong().toString() else if (r == floor(r)) r.toLong().toString() else r.toString()
            return s + suffix
        }
        return when {
            n < 1000 -> n.toString()
            n < 999_500 -> fmt(n / 1e3, "k")
            n < 999_500_000 -> fmt(n / 1e6, "M")
            else -> fmt(n / 1e9, "B")
        }
    }

    /** "97%" from Steam's vote score, or null when there are too few votes to mean much. */
    fun ratingText(score: Float?, votesUp: Long?, votesDown: Long?): String? {
        val votes = (votesUp ?: 0) + (votesDown ?: 0)
        if (score == null || votes < MIN_VOTES) return null
        return jsRound(score.toDouble() * 100).toLong().toString() + "%"
    }

    /** 247733830 -> "248 MB", 1500000 -> "1.5 MB" (decimal units, like Android and Steam); 0 -> "". */
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return ""
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var n = bytes.toDouble()
        var i = 0
        while (n >= 1000 && i < units.size - 1) {
            n /= 1000
            i++
        }
        return if (i == 0) "${jsRound(n).toLong()} B" else String.format(Locale.ROOT, if (n >= 100) "%.0f %s" else "%.1f %s", n, units[i])
    }

    /** Short type label for dense rows: "Application" -> "App". */
    fun typeLabel(type: String): String = if (type == "Application") "App" else type

    /** Why an item probably can't be used in the Android app, or null (Video works as it is, Scene after conversion). */
    fun phoneWarning(type: String?): String? = when (type) {
        "Web" -> "Web wallpapers are not listed as supported on Android and will probably not work."
        "Application" -> "Application wallpapers are Windows-only and will not work on Android."
        else -> null
    }

    private val RES_TAG = Regex("^(?:(Ultrawide|Portrait|Dual|Triple) )?(\\d{3,5}) x (\\d{3,5})$")
    private val SD_TAG = Regex("^(?:(Ultrawide|Portrait|Dual|Triple) )?Standard Definition$")

    data class Resolution(val w: Int, val h: Int, val variant: String)

    /** "Ultrawide 2560 x 1080" -> Resolution(2560, 1080, "Ultrawide"); anything else -> null. */
    fun parseResolutionTag(name: String): Resolution? {
        val m = RES_TAG.matchEntire(name.trim()) ?: return null
        return Resolution(m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[1])
    }

    /**
     * Compact resolution for an item's tags: "3840×2160", "1080×1920" (portrait reads taller
     * than wide), or "Dynamic" / "SD" / "Oversized". Several resolution tags: the largest; on a
     * tie the Portrait one. "" if none.
     */
    fun resolutionLabel(tags: List<String>): String {
        var best: Resolution? = null
        var bestArea = -1L
        for (t in tags) {
            val r = parseResolutionTag(t) ?: continue
            val area = r.w.toLong() * r.h
            if (area > bestArea || (area == bestArea && r.variant == "Portrait")) {
                best = r
                bestArea = area
            }
        }
        best?.let { return "${it.w}×${it.h}" }
        if ("Dynamic resolution" in tags) return "Dynamic"
        if ("Oversized" in tags) return "Oversized"
        for (t in tags) {
            val m = SD_TAG.matchEntire(t) ?: continue
            return if (m.groupValues[1].isNotEmpty()) m.groupValues[1] + " SD" else "SD"
        }
        return ""
    }

    /** JavaScript's Math.round: halves round up (towards positive infinity). */
    private fun jsRound(v: Double): Double = floor(v + 0.5)
}
