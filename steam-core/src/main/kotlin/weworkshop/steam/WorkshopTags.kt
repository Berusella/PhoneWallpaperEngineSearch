package weworkshop.steam

/**
 * Wallpaper Engine Workshop tag groups, ported from we-browser's tags.py.
 *
 * Steam doesn't expose tag groups or a tag list, so the grouping was built by hand from
 * sampled responses. [WorkshopTag.total] is the Web API total for that tag alone (all-time,
 * unfiltered) as of [AS_OF]; it is a hint for the filter UI, not a live count.
 */
data class WorkshopTag(
    val name: String,
    val total: Int,
    /** The tag appeared in sampled responses (false: it exists, but only a total was seen). */
    val seen: Boolean,
    /** Hidden or greyed out in the UI ("Application": its only item is hidden by Steam). */
    val disabled: Boolean = false,
    /** Another group that uses the same tag string; it is the same tag in the API. */
    val sharedWith: String? = null,
    val note: String? = null,
)

object WorkshopTags {
    const val AS_OF = "2026-11-29"

    /** Group name -> tags, in the suggested display order of the filter UI. */
    val GROUPS: Map<String, List<WorkshopTag>> = linkedMapOf(
        "Type" to listOf(
            WorkshopTag("Scene", 1733144, true),
            WorkshopTag("Video", 1434662, true),
            WorkshopTag("Web", 112121, true),
            WorkshopTag(
                "Application", 1, false, disabled = true,
                note = "only match is result=9 (hidden); effectively 0 usable items",
            ),
        ),
        "Age Rating" to listOf(
            WorkshopTag("Everyone", 2707742, true),
            WorkshopTag("Questionable", 193198, true),
            WorkshopTag("Mature", 380106, true),
        ),
        "Genre" to listOf(
            WorkshopTag("Abstract", 73366, true),
            WorkshopTag("Animal", 42943, true),
            WorkshopTag("Anime", 859180, true),
            WorkshopTag("Cartoon", 68262, true),
            WorkshopTag("CGI", 32324, true),
            WorkshopTag("Cyberpunk", 29927, true),
            WorkshopTag("Fantasy", 47000, true),
            WorkshopTag("Game", 503602, true),
            WorkshopTag("Girls", 155304, true),
            WorkshopTag("Guys", 20819, true),
            WorkshopTag("Landscape", 51595, true),
            WorkshopTag("Medieval", 9927, false),
            WorkshopTag("Memes", 42199, true),
            WorkshopTag("MMD", 57230, true),
            WorkshopTag("Music", 136560, true),
            WorkshopTag("Nature", 29131, true),
            WorkshopTag("Pixel art", 15762, true),
            WorkshopTag("Relaxing", 47750, true),
            WorkshopTag("Retro", 14171, true),
            WorkshopTag("Sci-Fi", 45550, true),
            WorkshopTag("Sports", 18571, true),
            WorkshopTag("Technology", 15800, true),
            WorkshopTag("Television", 23494, true),
            WorkshopTag("Vehicle", 66023, true),
            WorkshopTag("Unspecified", 876134, true),
        ),
        "Resolution" to listOf(
            WorkshopTag("1280 x 720", 216671, true),
            WorkshopTag("1366 x 768", 102428, true),
            WorkshopTag("1920 x 1080", 1122949, true),
            WorkshopTag("2560 x 1440", 249780, true),
            WorkshopTag("3840 x 2160", 596603, true),
            WorkshopTag("Ultrawide 2560 x 1080", 16388, true),
            WorkshopTag("Ultrawide 3440 x 1440", 42351, true),
            WorkshopTag("Portrait 720 x 1280", 17200, true),
            WorkshopTag("Portrait 1080 x 1920", 21156, true),
            WorkshopTag("Portrait 1440 x 2560", 9936, true),
            WorkshopTag("Portrait 2160 x 3840", 12519, true),
            WorkshopTag("Dual 3840 x 1080", 6782, true),
            WorkshopTag("Dual 5120 x 1440", 4415, true),
            WorkshopTag("Dual 7680 x 2160", 1537, true),
            WorkshopTag("Triple 4096 x 768", 106, false),
            WorkshopTag("Triple 5760 x 1080", 1980, false),
            WorkshopTag("Triple 7680 x 1440", 605, false),
            WorkshopTag("Triple 11520 x 2160", 45, false),
            WorkshopTag("Standard Definition", 142978, true),
            WorkshopTag("Ultrawide Standard Definition", 17935, true),
            WorkshopTag("Portrait Standard Definition", 18406, true),
            WorkshopTag("Dual Standard Definition", 538, false),
            WorkshopTag("Triple Standard Definition", 437, false),
            WorkshopTag("Dynamic resolution", 116301, true),
            WorkshopTag("Other resolution", 566811, true),
            WorkshopTag("Oversized", 2, true),
        ),
        "Category" to listOf(
            WorkshopTag("Wallpaper", 3136562, true),
            WorkshopTag("Preset", 143339, true),
            WorkshopTag("Asset", 1336, true),
        ),
        "Asset Type" to listOf(
            WorkshopTag("Image", 641, true),
            WorkshopTag("Particle", 348, true),
            WorkshopTag("Text", 240, true),
            WorkshopTag("Asset Pack", 240, true),
            WorkshopTag("Effect", 159, true),
            WorkshopTag("Script", 150, true),
            WorkshopTag("Composite", 109, true),
            WorkshopTag("Sound", 65, true),
            WorkshopTag("Model", 20, true),
        ),
        "Asset Genre" to listOf(
            WorkshopTag("Unspecified", 876134, true, sharedWith = "Genre"),
            WorkshopTag("Interactive", 112, true),
            WorkshopTag("Post Processing", 112, true),
            WorkshopTag("Audio visualizer", 183, true),
            WorkshopTag("Clock", 97, true),
            WorkshopTag("Background", 43, true),
            WorkshopTag("Character", 27, true),
            WorkshopTag("Space", 24, true),
            WorkshopTag("Magic", 11, true),
            WorkshopTag("Fire", 10, true),
            WorkshopTag("Smoke", 6, true),
            WorkshopTag("Abstract", 73366, true, sharedWith = "Genre"),
            WorkshopTag("Anime", 859180, true, sharedWith = "Genre"),
            WorkshopTag("Nature", 29131, true, sharedWith = "Genre"),
            WorkshopTag("CGI", 32324, true, sharedWith = "Genre"),
            WorkshopTag("Technology", 15800, true, sharedWith = "Genre"),
            WorkshopTag("Vehicle", 66023, true, sharedWith = "Genre"),
            WorkshopTag("Memes", 42199, true, sharedWith = "Genre"),
            WorkshopTag("Sports", 18571, true, sharedWith = "Genre"),
        ),
        "Script Type" to listOf(
            WorkshopTag("Vec3", 54, true),
            WorkshopTag("Boolean", 37, true),
            WorkshopTag("Number", 35, true),
            WorkshopTag("String", 20, true),
            WorkshopTag("Vec2", 4, true),
        ),
        "Miscellaneous" to listOf(
            WorkshopTag("Audio responsive", 307661, true),
            WorkshopTag("Customizable", 151779, true),
            WorkshopTag("No Animation", 232098, true),
            WorkshopTag("Video Texture", 58984, true),
            WorkshopTag("Media Integration", 30789, true),
            WorkshopTag("HDR", 26676, true),
            WorkshopTag("Approved", 17100, true),
            WorkshopTag("Puppet Warp", 12798, true),
            WorkshopTag("3D", 964, true),
            WorkshopTag("User Shortcut", 387, true),
            WorkshopTag("Scripted Layer", 49, true),
            WorkshopTag("Fullscreen", 44, true),
        ),
    )

    // Lower-cased lookups used when mapping items (Steam matches tags case-insensitively).
    val TYPE_TAGS: Map<String, String> = lookup("Type")
    val AGE_TAGS: Map<String, String> = lookup("Age Rating")
    val CATEGORY_TAGS: Map<String, String> = lookup("Category")

    /** The tag [name] in [group] (case-insensitive), or null. */
    fun find(group: String, name: String): WorkshopTag? =
        GROUPS.entries.firstOrNull { it.key.equals(group, ignoreCase = true) }
            ?.value?.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun lookup(group: String): Map<String, String> =
        GROUPS.getValue(group).associate { it.name.lowercase() to it.name }
}
