package weworkshop.steam

import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.PublishedFileDetails

/**
 * One Workshop item in the shape the app shows, ported from `normalize_item()` in we-browser's
 * steam_api.py. Vote fields are null when Steam sent no vote data. [full] is filled only for
 * detail requests.
 */
data class WorkshopItem(
    val id: Long,
    val title: String,
    val previewUrl: String,
    /** "Scene", "Video", "Web", "Application" or null. */
    val type: String?,
    val ageRating: String?,
    val category: String?,
    val tags: List<String>,
    val fileSize: Long,
    val subscriptions: Long,
    /** sort=subscribed orders by this lifetime count, not by current [subscriptions]. */
    val lifetimeSubscriptions: Long,
    val favorited: Long,
    val views: Long,
    val score: Float?,
    val votesUp: Long?,
    val votesDown: Long?,
    val timeCreated: Long,
    val timeUpdated: Long,
    val creatorId: Long,
    val creatorName: String?,
    val shortDescription: String,
    val full: WorkshopItemDetails? = null,
) {
    val steamUrl: String get() = steamPageUrl(id)

    companion object {
        /** A link only; the app never fetches steamcommunity.com pages. */
        fun steamPageUrl(id: Long) = "https://steamcommunity.com/sharedfiles/filedetails/?id=$id"
    }
}

/** Extra fields for the detail screen (normalize_item with full=True). */
data class WorkshopItemDetails(
    /** Full text, BBCode intact. */
    val description: String,
    val lifetimeFavorited: Long,
    val followers: Long,
    val numComments: Long,
    val previews: List<WorkshopPreview>,
    val children: List<Long>,
    val maybeInappropriateSex: Boolean,
    val maybeInappropriateViolence: Boolean,
)

sealed interface WorkshopPreview {
    data class Image(val url: String) : WorkshopPreview
    data class YouTube(val videoId: String) : WorkshopPreview
}

/**
 * One page of QueryFiles results. [nextCursor] is null when there are no more pages: Steam
 * returned no items, no cursor, or echoed the cursor we sent (we-browser `search()`).
 */
data class Page(
    val total: Long,
    val nextCursor: String?,
    val items: List<WorkshopItem>,
    /** Entries Steam returned, including hidden ones (result != 1) that [items] leaves out. */
    val rawCount: Int = items.size,
) {
    val hasMore: Boolean get() = nextCursor != null

    companion object {
        fun of(total: Long, sentCursor: String, nextCursor: String?, rawCount: Int, items: List<WorkshopItem>): Page {
            val more = rawCount > 0 && !nextCursor.isNullOrEmpty() && nextCursor != sentCursor
            return Page(total, if (more) nextCursor else null, items, rawCount)
        }
    }
}

/** protobuf [PublishedFileDetails] -> [WorkshopItem] (normalize_item). */
object WorkshopItemMapper {
    /** Steam's EResult.OK; other results are hidden or deleted items and are skipped. */
    const val RESULT_OK = 1
    private const val SHORT_DESCRIPTION_FALLBACK = 256

    fun isVisible(d: PublishedFileDetails): Boolean = d.result == RESULT_OK

    fun map(d: PublishedFileDetails, names: Map<Long, String> = emptyMap(), full: Boolean = false): WorkshopItem {
        val tags = d.tagsList.map { it.tag }.filter { it.isNotEmpty() }
        val low = tags.map { it.lowercase() }
        fun pick(lookup: Map<String, String>) = low.firstNotNullOfOrNull { lookup[it] }
        val vote = if (d.hasVoteData()) d.voteData else null
        val description = d.fileDescription
        val shortDescription = d.shortDescription
        return WorkshopItem(
            id = d.publishedfileid,
            title = d.title,
            previewUrl = d.previewUrl,
            type = pick(WorkshopTags.TYPE_TAGS),
            ageRating = pick(WorkshopTags.AGE_TAGS),
            category = pick(WorkshopTags.CATEGORY_TAGS),
            tags = tags,
            fileSize = d.fileSize,
            subscriptions = d.subscriptions.u32(),
            lifetimeSubscriptions = d.lifetimeSubscriptions.u32(),
            favorited = d.favorited.u32(),
            views = d.views.u32(),
            score = vote?.takeIf { it.hasScore() }?.score,
            votesUp = vote?.takeIf { it.hasVotesUp() }?.votesUp?.u32(),
            votesDown = vote?.takeIf { it.hasVotesDown() }?.votesDown?.u32(),
            timeCreated = d.timeCreated.u32(),
            timeUpdated = d.timeUpdated.u32(),
            creatorId = d.creator,
            creatorName = names[d.creator],
            shortDescription = if (full) shortDescription.ifEmpty { WorkshopQuery.takeCodePoints(description, SHORT_DESCRIPTION_FALLBACK) } else shortDescription,
            full = if (!full) null else WorkshopItemDetails(
                description = description,
                lifetimeFavorited = d.lifetimeFavorited.u32(),
                followers = d.followers.u32(),
                numComments = d.numCommentsPublic.u32(),
                previews = d.previewsList.mapNotNull { p ->
                    when {
                        p.url.isEmpty() && p.youtubevideoid.isEmpty() -> null
                        p.previewType == 0 -> WorkshopPreview.Image(p.url)
                        else -> WorkshopPreview.YouTube(p.youtubevideoid)
                    }
                },
                children = d.childrenList.map { it.publishedfileid },
                maybeInappropriateSex = d.maybeInappropriateSex,
                maybeInappropriateViolence = d.maybeInappropriateViolence,
            ),
        )
    }

    /** uint32 fields arrive as Java ints. */
    private fun Int.u32(): Long = toLong() and 0xffffffffL
}
