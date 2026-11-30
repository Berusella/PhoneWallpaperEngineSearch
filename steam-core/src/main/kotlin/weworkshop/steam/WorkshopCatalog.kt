package weworkshop.steam

import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPlayerSteamclient.CPlayer_GetPlayerLinkDetails_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_GetDetails_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_GetDetails_Response
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_QueryFiles_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_QueryFiles_Response
import `in`.dragonbra.javasteam.rpc.service.Player
import `in`.dragonbra.javasteam.rpc.service.PublishedFile
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages

/** Search, item details and author names for the Wallpaper Engine Workshop. */
interface WorkshopCatalog {
    /** One page of results; pass [Page.nextCursor] to get the next one. */
    suspend fun query(query: WorkshopQuery, cursor: String = WorkshopQuery.FIRST_CURSOR): Page

    /** Full details for [ids], in the order Steam returns them. Hidden, deleted and non-Wallpaper Engine items are left out. */
    suspend fun details(ids: List<Long>): List<WorkshopItem>

    /** SteamID64 -> persona name for the accounts Steam knows; unknown ids are missing from the map. */
    suspend fun personaNames(steamIds: List<Long>): Map<Long, String>
}

/**
 * [WorkshopCatalog] over a logged-on [SteamSession]: the PublishedFile and Player unified
 * services on the CM connection, so no Web API key is involved. Calls may run in parallel on
 * the same session.
 */
class CmCatalog(
    private val session: SteamSession,
    private val timeoutMs: Long = 20_000,
) : WorkshopCatalog {
    private val unified: SteamUnifiedMessages
        get() = requireNotNull(session.client.getHandler(SteamUnifiedMessages::class.java))
    private val publishedFile: PublishedFile by lazy { unified.createService(PublishedFile::class.java) }
    private val player: Player by lazy { unified.createService(Player::class.java) }

    override suspend fun query(query: WorkshopQuery, cursor: String): Page {
        val params = query.params(cursor)
        val body = queryRaw(params)
        val raw = body.publishedfiledetailsList
        val items = raw.filter(WorkshopItemMapper::isVisible).map { WorkshopItemMapper.map(it) }
        val next = if (body.hasNextCursor()) body.nextCursor else null
        return Page.of(body.total.toLong() and 0xffffffffL, params.cursor, next, raw.size, items)
    }

    /** The raw QueryFiles answer (the CLI's spike checks look at fields the mapper drops). */
    suspend fun queryRaw(params: QueryFilesParams): CPublishedFile_QueryFiles_Response =
        publishedFile.queryFiles(params.toRequest()).awaitOk(timeoutMs, "query the Workshop").build()

    override suspend fun details(ids: List<Long>): List<WorkshopItem> =
        detailsRaw(ids).publishedfiledetailsList
            .filter { WorkshopItemMapper.isVisible(it) && it.consumerAppid in setOf(0, WorkshopQuery.APP_ID) }
            .map { WorkshopItemMapper.map(it, full = true) }

    suspend fun detailsRaw(ids: List<Long>): CPublishedFile_GetDetails_Response {
        if (ids.isEmpty()) return CPublishedFile_GetDetails_Response.getDefaultInstance()
        val request = CPublishedFile_GetDetails_Request.newBuilder()
            .setAppid(WorkshopQuery.APP_ID)
            .addAllPublishedfileids(ids)
            .setIncludetags(true)
            .setIncludevotes(true)
            .setIncludeadditionalpreviews(true)
            .setIncludechildren(true)
            .build()
        return publishedFile.getDetails(request).awaitOk(timeoutMs, "get Workshop item details").build()
    }

    override suspend fun personaNames(steamIds: List<Long>): Map<Long, String> {
        val out = LinkedHashMap<Long, String>()
        for (batch in steamIds.filter { it != 0L }.distinct().chunked(NAMES_PER_REQUEST)) {
            val request = CPlayer_GetPlayerLinkDetails_Request.newBuilder().addAllSteamids(batch).build()
            val body = player.getPlayerLinkDetails(request).awaitOk(timeoutMs, "look up author names")
            for (account in body.accountsList) {
                val pub = account.publicData
                if (pub.hasPersonaName()) out[pub.steamid] = pub.personaName
            }
        }
        return out
    }

    companion object {
        /** we-browser batches GetPlayerSummaries by 100; the CM call is assumed to take as many (see README). */
        const val NAMES_PER_REQUEST = 100
    }
}

/** [QueryFilesParams] -> the protobuf request sent over the CM connection. */
fun QueryFilesParams.toRequest(): CPublishedFile_QueryFiles_Request {
    val b = CPublishedFile_QueryFiles_Request.newBuilder()
        .setAppid(appId)
        .setQueryType(queryType)
        .setCursor(cursor)
        .setNumperpage(numPerPage)
    if (totalOnly) b.setTotalonly(true)
    days?.let { b.setDays(it) }
    searchText?.let { b.setSearchText(it) }
    for (group in tagGroups) b.addTaggroupsBuilder().addAllTags(group)
    b.addAllExcludedtags(excludedTags)
    language?.let { b.setLanguage(it) }
    if (returns.tags) b.setReturnTags(true)
    if (returns.voteData) b.setReturnVoteData(true)
    if (returns.shortDescription) b.setReturnShortDescription(true)
    if (returns.previews) b.setReturnPreviews(true)
    if (returns.details) b.setReturnDetails(true)
    if (returns.children) b.setReturnChildren(true)
    if (returns.kvTags) b.setReturnKvTags(true)
    return b.build()
}
