package weworkshop.cli

import `in`.dragonbra.javasteam.steam.handlers.steamfriends.SteamFriends
import `in`.dragonbra.javasteam.steam.handlers.steamfriends.callback.PersonaStateCallback
import `in`.dragonbra.javasteam.types.SteamID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import weworkshop.steam.CmCatalog
import weworkshop.steam.GroupTag
import weworkshop.steam.MatchMode
import weworkshop.steam.Page
import weworkshop.steam.RecordLine
import weworkshop.steam.ReturnFlags
import weworkshop.steam.SteamSession
import weworkshop.steam.WorkshopItemMapper
import weworkshop.steam.WorkshopPreview
import weworkshop.steam.WorkshopQuery
import weworkshop.steam.WorkshopSort
import java.util.concurrent.ConcurrentHashMap

/**
 * The catalogue commands (`query`, `item`, `names`). They print what the app will show and
 * the raw facts the keyless spike needs: totals, cursors, timings and which fields Steam
 * filled. Requests on one connection are spaced by `--delay` (default 1 s) to stay polite.
 */
object CatalogCli {
    class QueryOptions(
        val anonymous: Boolean,
        val query: WorkshopQuery,
        val cursor: String,
        val pages: Int,
        val delayMs: Long,
        val fields: Boolean,
        val rows: Int,
    )

    /** Parses `query` arguments; throws IllegalArgumentException with a usage message. */
    fun parseQuery(argv: List<String>): QueryOptions {
        val a = Args(argv)
        val anonymous = a.flag("--anonymous")
        val fields = a.flag("--fields")
        val text = a.value("--text") ?: ""
        val sort = a.value("--sort")?.let(WorkshopSort::of) ?: WorkshopSort.POPULAR
        val daysArg = a.value("--days")
        val days: Int? = when {
            daysArg == null -> 7
            daysArg.equals("all", ignoreCase = true) -> null
            else -> daysArg.toIntOrNull() ?: bad("--days needs a number or all")
        }
        val include = a.values("--tag").map {
            val i = it.indexOf(':')
            if (i <= 0 || i == it.length - 1) bad("--tag needs Group:Tag, e.g. 'Type:Scene'")
            GroupTag(it.substring(0, i), it.substring(i + 1))
        }
        val exclude = a.values("--exclude")
        val match = a.value("--match")?.let(MatchMode::of) ?: MatchMode.GROUP
        val cursor = a.value("--cursor") ?: WorkshopQuery.FIRST_CURSOR
        val n = a.value("--n")?.let { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: bad("--n needs a number (0 = total only)") } ?: 30
        val pages = a.value("--pages")?.toIntOrNull()?.takeIf { it in 1..200 } ?: 1
        val delayMs = a.value("--delay")?.toLongOrNull()?.takeIf { it >= 0 } ?: 1000L
        val rows = a.value("--rows")?.toIntOrNull()?.takeIf { it >= 0 } ?: 10
        val language = a.value("--language")?.toIntOrNull()
        val returns = a.value("--return")?.let(::parseReturns) ?: ReturnFlags()
        a.finish()
        return QueryOptions(
            anonymous = anonymous,
            query = WorkshopQuery(
                text = text, sort = sort, days = days, include = include, exclude = exclude, match = match,
                perPage = if (n == 0) WorkshopQuery.DEFAULT_PER_PAGE else n, totalOnly = n == 0,
                returns = returns, language = language,
            ),
            cursor = cursor, pages = pages, delayMs = delayMs, fields = fields, rows = rows,
        ).also { it.query.params(it.cursor) } // rejects bad days before anything is sent
    }

    /** "tags,votes,short,previews,details,children,kv" or "none". */
    private fun parseReturns(s: String): ReturnFlags {
        val parts = s.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val known = setOf("none", "tags", "votes", "short", "previews", "details", "children", "kv")
        (parts - known).firstOrNull()?.let { bad("--return: unknown '$it' (use ${known.joinToString(",")})") }
        return ReturnFlags(
            tags = "tags" in parts, voteData = "votes" in parts, shortDescription = "short" in parts,
            previews = "previews" in parts, details = "details" in parts, children = "children" in parts, kvTags = "kv" in parts,
        )
    }

    fun query(s: SteamSession, o: QueryOptions): Int = runBlocking {
        val catalog = CmCatalog(s)
        val seen = HashSet<Long>()
        var cursor = o.cursor
        val first = o.query.params(cursor)
        out(
            "query: sort=${o.query.sort.key} query_type=${first.queryType} days=${first.days ?: "-"} " +
                "taggroups=${first.tagGroups} excluded=${first.excludedTags} text=${first.searchText?.let { "\"$it\"" } ?: "-"} " +
                "numperpage=${first.numPerPage}${if (first.totalOnly) " totalonly" else ""} language=${first.language ?: "-"} " +
                "returns=${describe(first.returns)}",
        )
        val times = mutableListOf<Long>()
        for (pageNo in 1..o.pages) {
            if (pageNo > 1) delay(o.delayMs)
            val params = o.query.params(cursor)
            val t0 = System.nanoTime()
            val body = try {
                catalog.queryRaw(params)
            } catch (e: Exception) {
                out("page $pageNo: FAILED ${e.javaClass.simpleName}: ${e.message}")
                return@runBlocking 1
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            times += ms
            val raw = body.publishedfiledetailsList
            val items = raw.filter(WorkshopItemMapper::isVisible).map { WorkshopItemMapper.map(it) }
            val page = Page.of(body.total.toLong() and 0xffffffffL, params.cursor, body.nextCursor.takeIf { body.hasNextCursor() }, raw.size, items)
            val dupes = items.count { !seen.add(it.id) }
            val hidden = raw.size - items.size
            out(
                "page $pageNo: total ${page.total}, ${items.size} items" + (if (hidden > 0) " (+$hidden hidden)" else "") +
                    ", duplicates of earlier pages $dupes, ${ms} ms, ${body.serializedSize / 1024} KB, " +
                    "next ${page.nextCursor ?: "(end of results; Steam sent ${if (body.hasNextCursor()) "'${body.nextCursor}'" else "no cursor"})"}",
            )
            if (o.fields && raw.isNotEmpty()) {
                out(
                    "  fields filled: title ${raw.count { it.title.isNotEmpty() }}/${raw.size}, tags ${raw.count { it.tagsCount > 0 }}, " +
                        "vote_data ${raw.count { it.hasVoteData() }}, short_description ${raw.count { it.shortDescription.isNotEmpty() }}, " +
                        "file_description ${raw.count { it.fileDescription.isNotEmpty() }}, previews ${raw.count { it.previewsCount > 0 }}, " +
                        "children ${raw.count { it.childrenCount > 0 }}, kvtags ${raw.count { it.kvtagsCount > 0 }}, " +
                        "preview_url ${raw.count { it.previewUrl.isNotEmpty() }}, file_size ${raw.count { it.fileSize > 0 }}, " +
                        "creator ${raw.count { it.creator != 0L }}, language values ${raw.map { it.language }.distinct()}",
                )
            }
            if (pageNo == 1 || o.pages <= 3) items.take(o.rows).forEach { out(row(it)) }
            cursor = page.nextCursor ?: break
        }
        if (times.size > 1) out("timing: ${times.size} requests, median ${times.sorted()[times.size / 2]} ms, max ${times.max()} ms")
        0
    }

    /** [printDescription]: also print each full description (BBCode intact) between marker lines. */
    fun item(s: SteamSession, ids: List<Long>, printDescription: Boolean = false): Int = runBlocking {
        val catalog = CmCatalog(s)
        val t0 = System.nanoTime()
        val raw = catalog.detailsRaw(ids)
        val ms = (System.nanoTime() - t0) / 1_000_000
        out("GetDetails: ${raw.publishedfiledetailsCount} entries for ${ids.size} ids, ${ms} ms")
        for (d in raw.publishedfiledetailsList) {
            if (!WorkshopItemMapper.isVisible(d)) {
                out("${d.publishedfileid}: result ${d.result} (hidden or deleted)")
                continue
            }
            val it = WorkshopItemMapper.map(d, full = true)
            val f = it.full!!
            out("${it.id}: ${it.title}")
            out("  ${RecordLine.text(it, RecordLine.Density.FACTS)} | app ${d.consumerAppid} | creator ${it.creatorId}")
            out("  tags: ${it.tags.joinToString()}")
            out(
                "  votes: ${it.score?.let { s -> "%.3f".format(s) } ?: "-"} up ${it.votesUp ?: "-"} down ${it.votesDown ?: "-"} | " +
                    "subs ${it.subscriptions} lifetime ${it.lifetimeSubscriptions} favorited ${it.favorited} views ${it.views} " +
                    "comments ${f.numComments} followers ${f.followers}",
            )
            out(
                "  description: ${f.description.length} chars, short: ${it.shortDescription.take(70).replace('\n', ' ')}... | " +
                    "previews: ${f.previews.count { p -> p is WorkshopPreview.Image }} images, " +
                    "${f.previews.count { p -> p is WorkshopPreview.YouTube }} YouTube | children: ${f.children}",
            )
            if (printDescription) {
                out("----- description ${it.id} -----")
                out(f.description)
                out("----- end ${it.id} -----")
            }
        }
        0
    }

    /** Author names through Player.GetPlayerLinkDetails (default) or SteamFriends persona requests (`--friends`). */
    fun names(s: SteamSession, ids: List<Long>, viaFriends: Boolean): Int = runBlocking {
        val t0 = System.nanoTime()
        val names: Map<Long, String> = if (viaFriends) friendsNames(s, ids) else CmCatalog(s).personaNames(ids)
        val ms = (System.nanoTime() - t0) / 1_000_000
        out("names (${if (viaFriends) "SteamFriends persona state" else "Player.GetPlayerLinkDetails"}): ${names.size} of ${ids.distinct().size} ids, ${ms} ms")
        ids.distinct().take(10).forEach { out("  $it -> ${names[it] ?: "(none)"}") }
        0
    }

    /** Creator ids from the first [n] items of a popular query, for testing name lookups in bulk. */
    fun creatorsFromQuery(s: SteamSession, n: Int): List<Long> = runBlocking {
        CmCatalog(s).query(WorkshopQuery(perPage = n)).items.map { it.creatorId }.also { delay(1000) }
    }

    private suspend fun friendsNames(s: SteamSession, ids: List<Long>): Map<Long, String> {
        val got = ConcurrentHashMap<Long, String>()
        val sub = s.subscribe(PersonaStateCallback::class.java) { cb: PersonaStateCallback ->
            val name = cb.playerName
            if (!name.isNullOrEmpty()) got[cb.friendId.convertToUInt64()] = name
        }
        try {
            val friends = requireNotNull(s.client.getHandler(SteamFriends::class.java))
            friends.requestFriendInfo(ids.distinct().map { SteamID(it) }, PERSONA_FLAG_PLAYER_NAME)
            withTimeoutOrNull(10_000) {
                while (got.size < ids.distinct().size) delay(200)
            }
        } finally {
            sub.close()
        }
        return got
    }

    private const val PERSONA_FLAG_PLAYER_NAME = 2 // EClientPersonaStateFlag.PlayerName

    private fun row(it: weworkshop.steam.WorkshopItem): String {
        val title = it.title.replace(Regex("\\s+"), " ")
        val short = if (title.codePointCount(0, title.length) > 60) title.substring(0, title.offsetByCodePoints(0, 59)) + "…" else title
        return "  ${it.id}  ${RecordLine.text(it)}  | $short"
    }

    private fun describe(r: ReturnFlags): String = listOfNotNull(
        "tags".takeIf { r.tags }, "votes".takeIf { r.voteData }, "short".takeIf { r.shortDescription },
        "previews".takeIf { r.previews }, "details".takeIf { r.details }, "children".takeIf { r.children }, "kv".takeIf { r.kvTags },
    ).joinToString(",").ifEmpty { "none" }

    private fun bad(msg: String): Nothing = throw IllegalArgumentException(msg)

    /** Minimal option parser: flags, single values and repeated values; leftovers are an error. */
    private class Args(argv: List<String>) {
        private val rest = argv.toMutableList()
        fun flag(name: String): Boolean = rest.remove(name)
        fun value(name: String): String? {
            val i = rest.indexOf(name)
            if (i < 0) return null
            if (i == rest.size - 1) bad("$name needs a value")
            val v = rest[i + 1]
            rest.removeAt(i); rest.removeAt(i)
            return v
        }
        fun values(name: String): List<String> = generateSequence { value(name) }.toList()
        fun finish() {
            if (rest.isNotEmpty()) bad("unexpected argument '${rest.first()}'")
        }
    }
}
