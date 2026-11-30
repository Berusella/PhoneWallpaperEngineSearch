package io.github.berusella.wesearch.screenshots

import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopItemDetails
import weworkshop.steam.WorkshopPreview

/**
 * Invented detail-screen data (no real users or items). Preview URLs are https so they pass
 * the screen's link check; the fake image loader colours them by their last number.
 */
object DetailFixtures {
    private fun img(n: Int) = "https://images.example.invalid/p/$n"

    /** Exercises every supported BBCode tag, a bare link and a refused javascript: link. */
    val description = """
        [h1]Neon harbour[/h1]
        A slow camera drift over a harbour city at night: rain on the water, lights in the windows, a ferry now and then.

        [h2]Features[/h2]
        [list]
        [*][b]Audio responsive[/b] skyline
        [*]Clock in the corner ([i]can be turned off[/i])
        [*]Runs at 30 FPS by default
        [/list]
        [h3]Settings[/h3]
        [olist]
        [*]Open the wallpaper's properties
        [*]Pick a colour for the neon signs
        [/olist]
        [quote]Made for 4K screens; looks fine at 1080p too.[/quote]
        [code]rain_density = 0.0 .. 1.0
        fog = on | off[/code]
        More pictures: [url=https://example.com/gallery]gallery[/url], questions: https://example.com/support.
        [hr][/hr]
        [u]Underlined[/u], [strike]struck[/strike], and [url=javascript:alert(1)]a link that is not one[/url].
        [spoiler]The cat shows up at midnight.[/spoiler]
        Version history
        1.2 Fog setting
        1.1 Ferry
        1.0 First release
    """.trimIndent()

    /** 30 tags: real Workshop tags (buttons) and two unknown ones (plain text). */
    val manyTags = listOf(
        "Scene", "Everyone", "3840 x 2160", "Anime", "Cyberpunk", "Fantasy", "Game", "Landscape", "Nature", "Pixel art",
        "Relaxing", "Sci-Fi", "Technology", "Vehicle", "Abstract", "Animal", "City", "Girls", "Music", "Space",
        "Wallpaper", "Audio responsive", "Customizable", "HDR", "Approved", "Media Integration", "Video Texture",
        "Puppet Warp", "Rain sounds", "Made with love",
    )

    private val base = BrowseFixtures.items

    private fun details(description: String, previews: Int, youtube: Boolean = false, children: List<Long> = emptyList()) = WorkshopItemDetails(
        description = description,
        lifetimeFavorited = 0,
        followers = 0,
        numComments = 0,
        previews = (2..previews).map { WorkshopPreview.Image(img(it)) } + if (youtube) listOf(WorkshopPreview.YouTube("dQw4w9WgXcQ")) else emptyList(),
        children = children,
        maybeInappropriateSex = false,
        maybeInappropriateViolence = false,
    )

    /** Scene 4K: five pictures, long description, a YouTube preview. */
    val scene: WorkshopItem = base[0].copy(
        previewUrl = img(1),
        tags = listOf("Scene", "Everyone", "3840 x 2160", "Cyberpunk", "Landscape", "Audio responsive", "Wallpaper"),
        favorited = 21_480,
        views = 3_402_118,
        creatorId = 1,
        full = details(description, previews = 5, youtube = true),
    )

    /** The scene as the list knows it, before the details arrive. */
    val sceneInstant: WorkshopItem = scene.copy(full = null, favorited = 0, views = 0)

    val sceneManyTags: WorkshopItem = scene.copy(tags = manyTags)

    /** Video 3840 x 2160: the decoder warning above Download. */
    val video4k: WorkshopItem = base[1].copy(
        previewUrl = img(2),
        favorited = 3_100,
        views = 402_300,
        full = details("Lanterns and falling petals, 60 FPS.\nNo sound.", previews = 3),
    )

    /** Web item: warning above Download, confirm dialog. */
    val web: WorkshopItem = base[3].copy(
        previewUrl = img(4),
        tags = listOf("Web", "Everyone", "2560 x 1440", "Pixel art"),
        full = details("A clock made of pixel trees. [b]Needs a mouse[/b] for the settings panel.", previews = 1),
    )

    /** A favorite Steam no longer lists. */
    val gone: WorkshopItem = base[16].copy(previewUrl = img(7))

    /** Favorites in the tab (newest first), from the Browse fixtures with https previews. */
    val favorites: List<WorkshopItem> = listOf(0, 1, 3, 5, 6, 9, 13, 16, 17).map { i -> base[i].copy(previewUrl = img(i + 1)) }
}
