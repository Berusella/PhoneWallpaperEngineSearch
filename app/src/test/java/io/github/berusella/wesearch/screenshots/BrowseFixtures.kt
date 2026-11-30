package io.github.berusella.wesearch.screenshots

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import weworkshop.steam.WorkshopItem

/**
 * Invented Browse fixtures (no real users or items): long and CJK titles, a Web item, items
 * without votes or with too few, portrait and dynamic resolutions, one without a preview.
 */
object BrowseFixtures {
    private fun item(
        n: Int, title: String, type: String?, tags: List<String>, size: Long, subs: Long,
        score: Float? = null, up: Long? = null, down: Long? = null, preview: Boolean = true,
    ) = WorkshopItem(
        id = 3_900_000_000L + n, title = title, previewUrl = if (preview) "fake://thumb/$n" else "", type = type,
        ageRating = "Everyone", category = "Wallpaper", tags = listOfNotNull(type) + tags, fileSize = size,
        subscriptions = subs, lifetimeSubscriptions = subs, favorited = 0, views = 0, score = score, votesUp = up,
        votesDown = down, timeCreated = 1_760_000_000, timeUpdated = 1_790_000_000, creatorId = 0, creatorName = null,
        shortDescription = "",
    )

    val items: List<WorkshopItem> = listOf(
        item(1, "Neon rain over a quiet harbour city at midnight, slow camera drift", "Scene", listOf("3840 x 2160"), 247_733_830, 1_084_019, 0.97f, 18_102, 372),
        item(2, "夜の桜と提灯 Night sakura lanterns 4K", "Video", listOf("3840 x 2160", "Anime"), 412_000_000, 88_310, 0.95f, 2_100, 90),
        item(3, "Lo-fi study room", "Scene", listOf("Dynamic resolution"), 120_400_000, 87, 0.8f, 5, 1),
        item(4, "Pixel forest clock", "Web", listOf("2560 x 1440"), 3_400_000, 950),
        item(5, "Aurora timelapse over a frozen lake", "Video", listOf("1920 x 1080"), 64_900_000, 40_200, 0.92f, 800, 41),
        item(6, "【動態壁紙】星空と少女 Starry sky girl ✦ 1080p", "Scene", listOf("1920 x 1080", "Anime"), 18_700_000, 512_400, 0.98f, 9_700, 120),
        item(7, "Ocean waves, portrait", "Video", listOf("Portrait 1080 x 1920"), 34_120_000, 12_345, 0.91f, 760, 60),
        item(8, "Mecha hangar idle loop", "Scene", listOf("2560 x 1440"), 156_000_000, 7_020, null, null, null),
        item(9, "", "Scene", listOf("1920 x 1080"), 9_800_000, 31, preview = false),
        item(10, "Rooftop cat watching the city lights, rain and thunder sounds, audio responsive", "Scene", listOf("3840 x 2160"), 98_000_000, 230_000, 0.96f, 3_000, 70),
        item(11, "Space station window", "Video", listOf("Ultrawide 3440 x 1440"), 210_000_000, 3_400, 0.89f, 120, 15),
        item(12, "Минималистичные часы Minimal clock", "Web", listOf("1920 x 1080"), 1_200_000, 16_900, 0.74f, 300, 105),
        item(13, "Desert highway at dusk", "Video", listOf("1920 x 1080"), 52_000_000, 2_210, 0.9f, 40, 4),
        item(14, "Koi pond", "Scene", listOf("Portrait 1440 x 2560"), 75_000_000, 61_000, 0.97f, 1_500, 46),
        item(15, "Glitch terminal", "Scene", listOf("Standard Definition"), 4_300_000, 820),
        item(16, "Autumn train crossing", "Video", listOf("3840 x 2160"), 980_000_000, 1_540, 0.93f, 70, 5),
        item(17, "Moonlit shrine", "Scene", listOf("2560 x 1440"), 33_000_000, 18_200, 0.99f, 900, 9),
        item(18, "Synthwave sunset drive", "Video", listOf("1920 x 1080"), 71_000_000, 302_000, 0.95f, 6_100, 300),
        item(19, "Rainy window café", "Scene", listOf("1920 x 1080"), 22_000_000, 41, 1f, 3, 0),
        item(20, "Galaxy spiral", "Scene", listOf("3840 x 2160"), 140_000_000, 9_900, 0.94f, 330, 21),
        item(21, "Snowy cabin, portrait", "Video", listOf("Portrait 720 x 1280"), 12_000_000, 5_600, 0.9f, 200, 22),
        item(22, "Underwater ruins", "Scene", listOf("1920 x 1080"), 61_000_000, 77_000, 0.96f, 2_200, 80),
        item(23, "Lighthouse storm", "Video", listOf("2560 x 1440"), 49_000_000, 3_300, 0.88f, 90, 12),
        item(24, "Cherry blossom path", "Scene", listOf("1920 x 1080"), 27_000_000, 140_000, 0.97f, 4_000, 110),
    )

    /** Hearts filled on a few tiles (both states show on the first screen). */
    val favorites = setOf(items[0].id, items[4].id, items[7].id)

    /** Two items carry the Downloaded mark. */
    val downloaded = setOf(items[2].id, items[6].id)

    const val TOTAL = 1_733_393L

    private val palette = intArrayOf(
        0xFF3A4656.toInt(), 0xFF52443A.toInt(), 0xFF3B5246.toInt(), 0xFF4B3D57.toInt(), 0xFF2F4A5C.toInt(),
        0xFF5A3F45.toInt(), 0xFF45503A.toInt(), 0xFF3D3F5C.toInt(), 0xFF5C5236.toInt(), 0xFF35524F.toInt(),
    )

    private fun colorFor(url: String): Int = palette[(url.substringAfterLast('/').toIntOrNull() ?: 0) % palette.size]

    /** Coil's preview hook: a flat bitmap per item instead of a network request. */
    @OptIn(ExperimentalCoilApi::class)
    val images = AsyncImagePreviewHandler { request ->
        val url = request.data as? String ?: ""
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(colorFor(url)) }.asImage()
    }
}

/** Runs [content] with the fake image loader (Coil uses the preview hook only in inspection mode). */
@OptIn(ExperimentalCoilApi::class)
@Composable
fun WithFakeImages(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalInspectionMode provides true,
        LocalAsyncImagePreviewHandler provides BrowseFixtures.images,
        content = content,
    )
}
