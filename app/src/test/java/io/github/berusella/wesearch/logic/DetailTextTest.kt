package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.WorkshopItem
import weworkshop.steam.WorkshopItemDetails
import weworkshop.steam.WorkshopPreview
import java.util.Locale
import java.util.TimeZone

class DetailTextTest {
    private fun item(type: String?, tags: List<String> = emptyList(), category: String? = "Wallpaper", full: WorkshopItemDetails? = null) = WorkshopItem(
        id = 2717470446, title = "T", previewUrl = "https://images.steamusercontent.com/ugc/1/", type = type, ageRating = "Everyone",
        category = category, tags = listOfNotNull(type) + tags, fileSize = 64_900_000, subscriptions = 40_200, lifetimeSubscriptions = 0,
        favorited = 0, views = 0, score = 0.92f, votesUp = 800, votesDown = 41, timeCreated = 1_764_460_800, timeUpdated = 0,
        creatorId = 0, creatorName = null, shortDescription = "", full = full,
    )

    private fun details(previews: List<WorkshopPreview> = emptyList(), children: List<Long> = emptyList()) =
        WorkshopItemDetails("d", 0, 0, 0, previews, children, maybeInappropriateSex = false, maybeInappropriateViolence = false)

    // ---- tags -> Group:Tag ---------------------------------------------------------------

    @Test
    fun tagKeyUsesTheFirstGroupInGroupOrder() {
        assertEquals("Genre:Anime", DetailText.tagKeyFor("Anime"))
        assertEquals("Type:Scene", DetailText.tagKeyFor("Scene"))
        assertEquals("Age Rating:Mature", DetailText.tagKeyFor("Mature"))
        assertEquals("Resolution:Portrait 1080 x 1920", DetailText.tagKeyFor("Portrait 1080 x 1920"))
        assertEquals("Miscellaneous:Audio responsive", DetailText.tagKeyFor("Audio responsive"))
        assertEquals("Genre:Anime", DetailText.tagKeyFor("anime")) // Steam matches tags case-insensitively
    }

    @Test
    fun tagOnlyInAssetGenreMapsThere() {
        val assetOnly = DEFAULT_GROUPS.getValue("Asset Genre").first { t -> DEFAULT_GROUPS.getValue("Genre").none { it.name == t.name } }
        assertEquals("Asset Genre:${assetOnly.name}", DetailText.tagKeyFor(assetOnly.name))
    }

    @Test
    fun unknownAndDisabledTagsHaveNoKey() {
        assertNull(DetailText.tagKeyFor("Application")) // disabled in the tag list
        assertNull(DetailText.tagKeyFor("Not a Workshop tag"))
        assertNull(DetailText.tagKeyFor(""))
    }

    // ---- links ---------------------------------------------------------------------------

    @Test
    fun steamPageUrlIsBuiltFromTheIdOnly() {
        assertEquals("https://steamcommunity.com/sharedfiles/filedetails/?id=2717470446", DetailText.steamPageUrl(2717470446))
        assertTrue(DetailText.isSteamPageUrl(DetailText.steamPageUrl(2717470446)))
        assertNull(DetailText.steamPageUrl(0))
        assertNull(DetailText.steamPageUrl(-1))
        for (bad in listOf(
            null, "http://steamcommunity.com/sharedfiles/filedetails/?id=1", "https://steamcommunity.com.evil.com/sharedfiles/filedetails/?id=1",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=1&x=javascript:", "javascript:alert(1)",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=", "https://evil.com/?https://steamcommunity.com/",
        )) {
            assertFalse("accepted $bad", DetailText.isSteamPageUrl(bad))
        }
    }

    @Test
    fun webUrlsMustBePlainHttp() {
        assertTrue(DetailText.isWebUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(DetailText.isWebUrl("javascript:alert(1)"))
        assertFalse(DetailText.isWebUrl("intent://x#Intent;end"))
        assertFalse(DetailText.isWebUrl(" https://e.com"))
        assertFalse(DetailText.isWebUrl(null))
    }

    @Test
    fun previewsAreImagesFirstThenYoutubeLinks() {
        val it = item(
            "Scene",
            full = details(
                listOf(
                    WorkshopPreview.Image("https://images.steamusercontent.com/ugc/2/"),
                    WorkshopPreview.Image("https://images.steamusercontent.com/ugc/1/"),
                    WorkshopPreview.Image("javascript:alert(1)"),
                    WorkshopPreview.YouTube("dQw4w9WgXcQ"),
                    WorkshopPreview.YouTube("bad id!"),
                ),
            ),
        )
        assertEquals(listOf("https://images.steamusercontent.com/ugc/1/", "https://images.steamusercontent.com/ugc/2/"), DetailText.previewImages(it))
        assertEquals(listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"), DetailText.previewLinks(it))
    }

    // ---- notes ---------------------------------------------------------------------------

    @Test
    fun sceneHasOnlyTheNeutralNote() {
        val n = DetailText.notes(item("Scene", listOf("3840 x 2160")))
        assertTrue(n.warnings.isEmpty())
        assertEquals(listOf(DetailText.SCENE_NOTE), n.infos)
        assertFalse(DetailText.needsDownloadConfirm(item("Scene")))
    }

    @Test
    fun videoAbove1080pWarnsAboveTheButton() {
        val n = DetailText.notes(item("Video", listOf("3840 x 2160")))
        assertEquals(listOf(DetailText.Note("Above 1080p:", DetailText.ABOVE_1080P_TEXT)), n.warnings)
        assertTrue(n.infos.isEmpty())
        assertTrue(DetailText.notes(item("Video", listOf("Oversized"))).warnings.isNotEmpty())
        assertTrue(DetailText.notes(item("Video", listOf("Ultrawide 2560 x 1080"))).warnings.isNotEmpty())
        // 1920 x 1080 and portrait 1080 x 1920 fit the decoder (1920 x 1088 either way).
        assertTrue(DetailText.notes(item("Video", listOf("1920 x 1080"))).warnings.isEmpty())
        assertTrue(DetailText.notes(item("Video", listOf("Portrait 1080 x 1920"))).warnings.isEmpty())
        assertTrue(DetailText.notes(item("Video", listOf("Dynamic resolution"))).warnings.isEmpty())
        assertFalse(DetailText.needsDownloadConfirm(item("Video", listOf("3840 x 2160"))))
        // Only videos: a 4K scene gets no decoder warning.
        assertTrue(DetailText.notes(item("Scene", listOf("Portrait 2160 x 3840"))).warnings.isEmpty())
    }

    @Test
    fun webAndApplicationWarnAndAsk() {
        val web = DetailText.notes(item("Web", listOf("1920 x 1080")))
        assertEquals("Web wallpapers are not listed as supported on Android and will probably not work.", web.warnings.single().text)
        assertTrue(DetailText.needsDownloadConfirm(item("Web")))
        val app = DetailText.notes(item("Application"))
        assertEquals("Application wallpapers are Windows-only and will not work on Android.", app.warnings.single().full)
        assertTrue(DetailText.needsDownloadConfirm(item("Application")))
    }

    @Test
    fun presetGetsItsNoteAndTheBaseWallpaperButton() {
        val p = item("Scene", category = "Preset", full = details(children = listOf(123L)))
        assertEquals(listOf(DetailText.SCENE_NOTE, DetailText.PRESET_NOTE), DetailText.notes(p).infos)
        assertEquals(listOf(123L to "Open the base wallpaper"), DetailText.relatedLabels(p))
        val two = item("Video", full = details(children = listOf(5L, 6L, 5L, 0L)))
        assertEquals(listOf(5L to "Open related item 1", 6L to "Open related item 2"), DetailText.relatedLabels(two))
    }

    // ---- facts and Details table ---------------------------------------------------------

    @Test
    fun factsFollowTheRecordLine() {
        val f = DetailText.facts(item("Video", listOf("3840 x 2160")))
        assertEquals(listOf("Type", "Resolution", "Size", "Subscribers", "Rating"), f.map { it.label })
        assertEquals(listOf("Video", "3840×2160", "64.9 MB", "40.2k", "92%"), f.map { it.value })
        assertTrue(DetailText.facts(item("Application")).first().let { it.value == "Application" && it.warn })
    }

    @Test
    fun detailRowsShowWhatIsKnown() {
        val utc = TimeZone.getTimeZone("UTC")
        val instant = DetailText.detailRows(item("Scene"), author = null, loaded = false, locale = Locale.US, zone = utc)
        assertEquals(listOf("Created", "Subscribers", "Votes", "File size", "Age rating", "Category", "ID"), instant.map { it.label })
        assertEquals("40,200", instant.first { it.label == "Subscribers" }.value)
        assertEquals("800 up, 41 down", instant.first { it.label == "Votes" }.value)
        val full = DetailText.detailRows(item("Scene"), author = "Someone", loaded = true, locale = Locale.US, zone = utc)
        assertEquals(listOf("Author", "Created", "Subscribers", "Favorites", "Views", "Votes"), full.map { it.label }.take(6))
        assertEquals("", DetailText.formatDate(0))
        assertTrue(DetailText.formatDate(1_764_460_800, Locale.US, utc).contains("2025"))
    }
}
