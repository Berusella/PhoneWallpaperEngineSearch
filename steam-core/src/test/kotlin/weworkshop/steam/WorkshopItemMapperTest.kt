package weworkshop.steam

import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.PublishedFileDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Built from the trimmed real response in we-browser's docs/steam-api-notes.md section 9. */
class WorkshopItemMapperTest {
    private fun tag(t: String) = PublishedFileDetails.Tag.newBuilder().setTag(t).setDisplayName(t)

    private val sample: PublishedFileDetails = PublishedFileDetails.newBuilder()
        .setResult(1)
        .setPublishedfileid(3326873240L)
        .setCreator(76561199211352973L)
        .setConsumerAppid(431960)
        .setFileSize(247733830L)
        .setPreviewUrl("https://images.steamusercontent.com/ugc/2397691894743578588/C6911936BA7D70B74A0A5603DD81FBDB74B68DF4/")
        .setTitle("【Time Variation时间变化】Elaina窗旁的伊蕾娜——夜莺Night【魔女之旅】Day Night Gradient")
        .setShortDescription("动态制作：-夜莺Night（bilibili/抖音）")
        .setFileDescription("[b]Full[/b] description")
        .setTimeCreated(1725764627)
        .setTimeUpdated(1795936279)
        .setNumCommentsPublic(80)
        .setSubscriptions(1084019)
        .setFavorited(89746)
        .setLifetimeSubscriptions(1716219)
        .setLifetimeFavorited(106078)
        .setViews(59136)
        .setFollowers(12)
        .addAllTags(
            listOf("Scene", "Anime", "Wallpaper", "Audio responsive", "Video Texture", "Customizable", "3840 x 2160", "Media Integration", "Everyone")
                .map { tag(it).build() },
        )
        .setVoteData(PublishedFileDetails.VoteData.newBuilder().setScore(0.9772800803184509f).setVotesUp(18102).setVotesDown(372))
        .addPreviews(PublishedFileDetails.Preview.newBuilder().setPreviewid(37719444).setSortorder(1).setYoutubevideoid("YYS4ZPeReTY").setPreviewType(1))
        .addPreviews(PublishedFileDetails.Preview.newBuilder().setPreviewid(1).setUrl("https://images.steamusercontent.com/ugc/1/A/").setPreviewType(0))
        .addPreviews(PublishedFileDetails.Preview.newBuilder().setPreviewid(2).setPreviewType(0)) // neither url nor video: dropped
        .addChildren(PublishedFileDetails.Child.newBuilder().setPublishedfileid(2717470446L).setFileType(0))
        .build()

    @Test
    fun listItemLikeNormalizeItem() {
        val it = WorkshopItemMapper.map(sample, names = mapOf(76561199211352973L to "Nightingale"))
        assertEquals(3326873240L, it.id)
        assertEquals(sample.title, it.title)
        assertEquals("Scene", it.type)
        assertEquals("Everyone", it.ageRating)
        assertEquals("Wallpaper", it.category)
        assertEquals(9, it.tags.size)
        assertEquals(247733830L, it.fileSize)
        assertEquals(1084019L, it.subscriptions)
        assertEquals(1716219L, it.lifetimeSubscriptions)
        assertEquals(89746L, it.favorited)
        assertEquals(59136L, it.views)
        assertEquals(0.97728f, it.score!!, 1e-5f)
        assertEquals(18102L, it.votesUp)
        assertEquals(372L, it.votesDown)
        assertEquals(1725764627L, it.timeCreated)
        assertEquals(1795936279L, it.timeUpdated)
        assertEquals(76561199211352973L, it.creatorId)
        assertEquals("Nightingale", it.creatorName)
        assertEquals("动态制作：-夜莺Night（bilibili/抖音）", it.shortDescription)
        assertEquals("https://steamcommunity.com/sharedfiles/filedetails/?id=3326873240", it.steamUrl)
        assertNull(it.full)
    }

    @Test
    fun fullItemHasDescriptionPreviewsAndChildren() {
        val f = WorkshopItemMapper.map(sample, full = true).full!!
        assertEquals("[b]Full[/b] description", f.description)
        assertEquals(106078L, f.lifetimeFavorited)
        assertEquals(12L, f.followers)
        assertEquals(80L, f.numComments)
        assertEquals(
            listOf(WorkshopPreview.YouTube("YYS4ZPeReTY"), WorkshopPreview.Image("https://images.steamusercontent.com/ugc/1/A/")),
            f.previews,
        )
        assertEquals(listOf(2717470446L), f.children)
        assertFalse(f.maybeInappropriateSex)
    }

    @Test
    fun missingVotesTagsAndDescriptionStayEmpty() {
        val bare = PublishedFileDetails.newBuilder().setResult(1).setPublishedfileid(5).addTags(tag("WEB")).build()
        val it = WorkshopItemMapper.map(bare)
        assertNull(it.score)
        assertNull(it.votesUp)
        assertNull(it.votesDown)
        assertEquals("Web", it.type) // case-insensitive lookup, canonical name back
        assertNull(it.ageRating)
        assertNull(it.creatorName)
        assertEquals("", it.title)
        // Detail view falls back to the first 256 code points of the description.
        val long = PublishedFileDetails.newBuilder().setResult(1).setFileDescription("é".repeat(300)).build()
        assertEquals("é".repeat(256), WorkshopItemMapper.map(long, full = true).shortDescription)
    }

    @Test
    fun uint32CountersAboveIntMaxStayPositive() {
        val big = PublishedFileDetails.newBuilder().setResult(1).setViews(-1).setTimeUpdated(-2).build()
        val it = WorkshopItemMapper.map(big)
        assertEquals(4294967295L, it.views)
        assertEquals(4294967294L, it.timeUpdated)
    }

    @Test
    fun hiddenItemsAreNotVisible() {
        assertTrue(WorkshopItemMapper.isVisible(sample))
        assertFalse(WorkshopItemMapper.isVisible(PublishedFileDetails.newBuilder().setResult(9).build()))
    }

    @Test
    fun pageEndDetectionLikeSearch() {
        val items = listOf(WorkshopItemMapper.map(sample))
        assertEquals("next", Page.of(10, "*", "next", 1, items).nextCursor)
        // Steam echoes the cursor we sent at the end.
        assertNull(Page.of(10, "abc", "abc", 1, items).nextCursor)
        assertNull(Page.of(10, "abc", "def", 0, emptyList()).nextCursor)
        assertNull(Page.of(10, "*", null, 1, items).nextCursor)
        assertNull(Page.of(10, "*", "", 1, items).nextCursor)
        // A page of only hidden items still has more after it.
        assertTrue(Page.of(10, "*", "next", 3, emptyList()).hasMore)
    }

    @Test
    fun recordLineFromMappedItem() {
        val it = WorkshopItemMapper.map(sample)
        assertEquals("Scene · 3840×2160 · 248 MB · 1.1M subs · 98%", RecordLine.text(it))
        assertEquals("Scene · 3840×2160 · 248 MB", RecordLine.text(it, RecordLine.Density.G3))
    }
}
