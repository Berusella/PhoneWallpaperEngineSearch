package io.github.berusella.wesearch.logic

import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopPreview
import weworkshop.steam.WorkshopTag
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What the detail screen says about an item, ported from detail.js and core.js (`phoneWarning`,
 * `phoneInfo`, `resolutionNote`, `steamUrl`, `formatDate`) and filters.js (`tagKeyFor`). Pure.
 */
object DetailText {
    const val SILENT_NOTE = "The Android app plays wallpapers without sound."
    const val PRESET_NOTE = "Preset: saved settings applied on top of another wallpaper."
    const val SCENE_NOTE = "Scene wallpaper: works on the phone after conversion (built in: Downloads, Convert for phone). " +
        "Some effects may be dropped or run slowly; choose Half, or the FPS limit in the Wallpaper Engine app, if it stutters."
    const val ABOVE_1080P_LEAD = "Above 1080p:"
    const val ABOVE_1080P_TEXT = "plays on this phone but may be glitchy. Widescreen wallpapers can be repositioned " +
        "with Free alignment in the app."

    /** The phone's hardware video decoder: 1920 x 1088 in either orientation (core.js PHONE_MAX_*). */
    private const val PHONE_MAX_LONG = 1920
    private const val PHONE_MAX_SHORT = 1088

    /** A warning above the Download button: an optional bold lead, then the text. */
    data class Note(val lead: String?, val text: String) {
        val full: String get() = listOfNotNull(lead, text).joinToString(" ")
    }

    /** [warnings] go above the Download button, [infos] (neutral) below the actions. */
    data class Notes(val warnings: List<Note>, val infos: List<String>)

    fun exceedsPhoneDecoder(r: RecordLine.Resolution): Boolean =
        maxOf(r.w, r.h) > PHONE_MAX_LONG || minOf(r.w, r.h) > PHONE_MAX_SHORT

    /** True for a Video item tagged with a resolution above what the phone decodes in hardware (or "Oversized"). */
    fun above1080p(tags: List<String>, type: String?): Boolean {
        if (type != "Video") return false
        return tags.any { t -> t == "Oversized" || RecordLine.parseResolutionTag(t)?.let { exceedsPhoneDecoder(it) } == true }
    }

    fun notes(item: WorkshopItem): Notes {
        val warnings = mutableListOf<Note>()
        RecordLine.phoneWarning(item.type)?.let { warnings += Note(null, it) }
        if (above1080p(item.tags, item.type)) warnings += Note(ABOVE_1080P_LEAD, ABOVE_1080P_TEXT)
        val infos = mutableListOf<String>()
        if (item.type == "Scene") infos += SCENE_NOTE
        if (item.category == "Preset") infos += PRESET_NOTE
        return Notes(warnings, infos)
    }

    /** Web and Application items: the Download button asks first. */
    fun needsDownloadConfirm(item: WorkshopItem): Boolean = RecordLine.phoneWarning(item.type) != null

    // ---- links ---------------------------------------------------------------------------

    private val STEAM_PAGE = Regex("^https://steamcommunity\\.com/sharedfiles/filedetails/\\?id=[0-9]{1,20}$")

    /** The item's Steam page, built from its numeric id only (never from stored or remote text). */
    fun steamPageUrl(id: Long): String? = if (id > 0) "https://steamcommunity.com/sharedfiles/filedetails/?id=$id" else null

    /** What MainActivity checks before it hands a Steam link to another app. */
    fun isSteamPageUrl(url: String?): Boolean = url != null && STEAM_PAGE.matches(url)

    /** http(s) links from descriptions and previews; anything else is refused. */
    fun isWebUrl(url: String?): Boolean = BbCode.safeUrl(url) == url && url != null

    /** Image previews to swipe through: the main preview first, then extra images, no duplicates, http(s) only. */
    fun previewImages(item: WorkshopItem): List<String> {
        val out = mutableListOf<String>()
        if (isWebUrl(item.previewUrl)) out += item.previewUrl
        for (p in item.full?.previews.orEmpty()) {
            if (p is WorkshopPreview.Image && isWebUrl(p.url) && p.url !in out) out += p.url
        }
        return out
    }

    /** Previews that are not pictures (YouTube), as plain links. */
    fun previewLinks(item: WorkshopItem): List<String> =
        item.full?.previews.orEmpty().filterIsInstance<WorkshopPreview.YouTube>().mapNotNull { BbCode.youtubeUrl(it.videoId) }.distinct()

    // ---- tags ----------------------------------------------------------------------------

    /**
     * "Anime" -> "Genre:Anime": the filter key for a tag as listed on an item, from the first
     * group in [Filters.GROUP_ORDER] that has it (filters.js tagKeyFor; so Genre wins over Asset
     * Genre). Null for unknown or disabled tags, which then show as plain text.
     */
    fun tagKeyFor(name: String, groups: Map<String, List<WorkshopTag>>? = DEFAULT_GROUPS): String? {
        if (groups == null || name.isBlank()) return null
        val order = Filters.GROUP_ORDER.filter { it in groups } + groups.keys.filter { it !in Filters.GROUP_ORDER }
        for (exact in listOf(true, false)) {
            for (g in order) {
                val info = groups[g]?.firstOrNull { if (exact) it.name == name else it.name.equals(name, ignoreCase = true) } ?: continue
                if (!info.disabled) return Filters.tagKey(g, info.name)
            }
        }
        return null
    }

    // ---- facts and the Details table -----------------------------------------------------

    /** One cell of the facts strip under the title. */
    data class Fact(val label: String, val value: String, val warn: Boolean = false)

    /** Type, Resolution, Size, Subscribers, Rating: the record line's tokens with labels, in its order. */
    /** Scene and Video items get the "Still preview" line when their main preview doesn't move. */
    fun saysStillPreview(type: String?): Boolean = type.equals("Scene", ignoreCase = true) || type.equals("Video", ignoreCase = true)

    fun facts(item: WorkshopItem): List<Fact> = RecordLine.tokens(item, RecordLine.Density.FACTS).map { t ->
        when (t.kind) {
            RecordLine.Kind.TYPE -> Fact("Type", item.type ?: t.text, t.warn)
            RecordLine.Kind.RESOLUTION -> Fact("Resolution", t.text)
            RecordLine.Kind.SIZE -> Fact("Size", t.text)
            RecordLine.Kind.SUBS -> Fact("Subscribers", RecordLine.compactNumber(item.subscriptions))
            RecordLine.Kind.RATING -> Fact("Rating", t.text)
        }
    }

    /** Unix seconds -> "29 Nov 2026" in [locale]; 0 or invalid -> "". */
    fun formatDate(unixSeconds: Long, locale: Locale = Locale.getDefault(), zone: TimeZone = TimeZone.getDefault()): String {
        if (unixSeconds <= 0) return ""
        val f = DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
        f.timeZone = zone
        return f.format(Date(unixSeconds * 1000))
    }

    fun formatCount(n: Long, locale: Locale = Locale.getDefault()): String = NumberFormat.getIntegerInstance(locale).format(n)

    data class Row(val label: String, val value: String)

    /**
     * The Details table (detail.js stats). [loaded]: the full details arrived, so zero counts
     * are real (a list item or a favorite snapshot doesn't carry views or favorites).
     * The author shows only when a name is known (signed in and the lookup worked).
     */
    fun detailRows(item: WorkshopItem, author: String?, loaded: Boolean, locale: Locale = Locale.getDefault(), zone: TimeZone = TimeZone.getDefault()): List<Row> {
        val rows = mutableListOf<Row>()
        fun add(label: String, value: String?) {
            if (!value.isNullOrBlank()) rows += Row(label, value)
        }
        add("Author", author ?: item.creatorName)
        add("Created", formatDate(item.timeCreated, locale, zone))
        add("Updated", formatDate(item.timeUpdated, locale, zone))
        if (loaded || item.subscriptions > 0) add("Subscribers", formatCount(item.subscriptions, locale))
        if (loaded || item.favorited > 0) add("Favorites", formatCount(item.favorited, locale))
        if (loaded || item.views > 0) add("Views", formatCount(item.views, locale))
        val up = item.votesUp
        val down = item.votesDown
        if (up != null && down != null && up + down > 0) add("Votes", "${formatCount(up, locale)} up, ${formatCount(down, locale)} down")
        add("File size", RecordLine.formatBytes(item.fileSize))
        add("Age rating", item.ageRating)
        add("Category", item.category)
        add("ID", item.id.takeIf { it > 0 }?.toString())
        return rows
    }

    /** Children to open from the detail screen: "Open the base wallpaper" for a preset (detail.js related). */
    fun relatedLabels(item: WorkshopItem): List<Pair<Long, String>> {
        val kids = item.full?.children.orEmpty().filter { it > 0 }.distinct().take(5)
        return kids.mapIndexed { i, id ->
            val label = when {
                item.category == "Preset" -> "Open the base wallpaper"
                kids.size > 1 -> "Open related item ${i + 1}"
                else -> "Open related item"
            }
            Pair(id, label)
        }
    }
}
