package io.github.berusella.wesearch.logic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import weworkshop.steam.WorkshopItem
import java.time.Instant

/**
 * A favorite: the compact snapshot a tile needs, so the Favorites tab draws without asking
 * Steam (core.js favSnapshot). Field names in JSON are the web app's, so its export file
 * imports here and the other way round. [id] stays a string of digits, as in the web app.
 */
data class FavSnapshot(
    val id: String,
    val title: String = "",
    val previewUrl: String? = null,
    val type: String? = null,
    val ageRating: String? = null,
    val category: String? = null,
    val tags: List<String> = emptyList(),
    val score: Double? = null,
    val votesUp: Double? = null,
    val votesDown: Double? = null,
    val subscriptions: Double? = null,
    val fileSize: Double? = null,
    /** Milliseconds since 1970 (Date.now() in the web app); 0 when unknown. */
    val addedAt: Double = 0.0,
) {
    val itemId: Long get() = id.toLongOrNull() ?: 0L
}

/** Pure list functions over favorites (core.js favAdd/favRemove/favRefresh/favMerge/favExport). Newest first. */
object Favorites {
    const val MAX = 5000
    const val MAX_IMPORT_BYTES = 5 * 1024 * 1024

    private val ID = Regex("^[0-9]{1,20}$")
    private val HTTP = Regex("^https?://", RegexOption.IGNORE_CASE)

    private fun str(v: JsonElement?, max: Int): String? =
        (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { if (it.length > max) it.substring(0, max) else it }

    private fun num(v: JsonElement?): Double? =
        (v as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.doubleOrNull?.takeIf { it.isFinite() }

    /** An id as the web app writes it: a string of digits, or a whole number. */
    private fun idOf(v: JsonElement?): String? {
        val p = v as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        val s = if (p.isString) {
            p.content
        } else {
            // A number: 3900000001 or 3.9e9 (String(id) in JavaScript gives the digits).
            val bd = p.content.toBigDecimalOrNull() ?: return null
            if (bd.signum() < 0 || bd.stripTrailingZeros().scale() > 0) return null
            bd.toBigInteger().toString()
        }
        // Canonical form ("0123" -> "123"), and no id 0: two spellings of one id would otherwise be two
        // favorites with the same item id, which the Favorites grid uses as its row key (review 1, B-M1).
        if (!ID.matches(s)) return null
        return s.toLongOrNull()?.takeIf { it > 0 }?.toString()
    }

    /** Anything decoded from JSON -> a clean snapshot, or null when it has no valid id (favSnapshot). */
    fun fromJson(el: JsonElement?, addedAt: Double? = null): FavSnapshot? {
        val o = el as? JsonObject ?: return null
        val id = idOf(o["id"]) ?: return null
        val tags = (o["tags"] as? JsonArray)?.mapNotNull { str(it, 60) }?.take(60) ?: emptyList()
        val preview = str(o["preview_url"], 600)?.takeIf { HTTP.containsMatchIn(it) }
        return FavSnapshot(
            id = id,
            title = str(o["title"], 300) ?: "",
            previewUrl = preview,
            type = str(o["type"], 30),
            ageRating = str(o["age_rating"], 30),
            category = str(o["category"], 30),
            tags = tags,
            score = num(o["score"]),
            votesUp = num(o["votes_up"]),
            votesDown = num(o["votes_down"]),
            subscriptions = num(o["subscriptions"]),
            fileSize = num(o["file_size"]),
            addedAt = addedAt ?: num(o["added_at"]) ?: 0.0,
        )
    }

    /** A Workshop item (list item or full details) -> snapshot. */
    fun snapshot(item: WorkshopItem, addedAt: Double): FavSnapshot? {
        if (item.id <= 0) return null
        return FavSnapshot(
            id = item.id.toString(),
            title = item.title.take(300),
            previewUrl = item.previewUrl.takeIf { HTTP.containsMatchIn(it) }?.take(600),
            type = item.type?.take(30),
            ageRating = item.ageRating?.take(30),
            category = item.category?.take(30),
            tags = item.tags.take(60).map { it.take(60) },
            score = item.score?.toDouble(),
            votesUp = item.votesUp?.toDouble(),
            votesDown = item.votesDown?.toDouble(),
            subscriptions = item.subscriptions.toDouble(),
            fileSize = item.fileSize.toDouble(),
            addedAt = addedAt,
        )
    }

    fun toJson(f: FavSnapshot): JsonObject = buildJsonObject {
        put("id", f.id)
        put("title", f.title)
        put("preview_url", f.previewUrl)
        put("type", f.type)
        put("age_rating", f.ageRating)
        put("category", f.category)
        put("tags", buildJsonArray { f.tags.forEach { add(JsonPrimitive(it)) } })
        put("score", f.score)
        put("votes_up", whole(f.votesUp))
        put("votes_down", whole(f.votesDown))
        put("subscriptions", whole(f.subscriptions))
        put("file_size", whole(f.fileSize))
        put("added_at", whole(f.addedAt))
    }

    /** Whole numbers as integers in JSON (18102, not 18102.0), like JSON.stringify. */
    private fun whole(v: Double?): JsonPrimitive {
        if (v == null) return JsonNull
        return if (v == Math.rint(v) && kotlin.math.abs(v) < 9.0e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)
    }

    /** The snapshot as a Workshop item for tiles and the detail screen's instant data. */
    fun toItem(f: FavSnapshot): WorkshopItem = WorkshopItem(
        id = f.itemId,
        title = f.title,
        previewUrl = f.previewUrl ?: "",
        type = f.type,
        ageRating = f.ageRating,
        category = f.category,
        tags = f.tags,
        fileSize = f.fileSize?.toLong() ?: 0,
        subscriptions = f.subscriptions?.toLong() ?: 0,
        lifetimeSubscriptions = f.subscriptions?.toLong() ?: 0,
        favorited = 0,
        views = 0,
        score = f.score?.toFloat(),
        votesUp = f.votesUp?.toLong(),
        votesDown = f.votesDown?.toLong(),
        timeCreated = 0,
        timeUpdated = 0,
        creatorId = 0,
        creatorName = null,
        shortDescription = "",
    )

    /** Any parsed JSON array -> clean list: invalid entries dropped, first occurrence of an id wins, capped (sanitizeFavorites). */
    fun sanitize(raw: JsonElement?): List<FavSnapshot> {
        val arr = raw as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<FavSnapshot>()
        for (x in arr) {
            val f = fromJson(x) ?: continue
            if (!seen.add(f.id)) continue
            out += f
            if (out.size >= MAX) break
        }
        return out
    }

    fun has(list: List<FavSnapshot>, id: Long): Boolean = list.any { it.id == id.toString() }

    fun get(list: List<FavSnapshot>, id: Long): FavSnapshot? = list.firstOrNull { it.id == id.toString() }

    /** At the front; the same list when the item is already there or has no valid id. */
    fun add(list: List<FavSnapshot>, item: WorkshopItem, nowMs: Long): List<FavSnapshot> {
        val snap = snapshot(item, nowMs.toDouble()) ?: return list
        if (list.any { it.id == snap.id }) return list
        return (listOf(snap) + list).take(MAX)
    }

    fun remove(list: List<FavSnapshot>, id: Long): List<FavSnapshot> {
        val s = id.toString()
        return if (list.none { it.id == s }) list else list.filter { it.id != s }
    }

    /** Fresher data for a stored favorite: same place, same added time (favRefresh). The same list when nothing changed. */
    fun refresh(list: List<FavSnapshot>, item: WorkshopItem): List<FavSnapshot> {
        val i = list.indexOfFirst { it.id == item.id.toString() }
        if (i < 0) return list
        val old = list[i]
        val next = snapshot(item, old.addedAt) ?: return list
        if (next == old) return list
        return list.toMutableList().also { it[i] = next }
    }

    sealed interface MergeResult {
        /** [duplicates]: already a favorite (or twice in the file); [invalid]: entries without a valid id. */
        data class Ok(val list: List<FavSnapshot>, val added: Int, val duplicates: Int, val invalid: Int, val capped: Boolean) : MergeResult
        data class Error(val message: String) : MergeResult
    }

    /**
     * Merges parsed JSON (an array, or the export object with `favorites`) into [list] (favMerge):
     * existing entries win, the result is ordered newest first by added time (stable) and capped.
     */
    fun merge(list: List<FavSnapshot>, raw: JsonElement?): MergeResult {
        val arr = when (raw) {
            is JsonArray -> raw
            is JsonObject -> raw["favorites"] as? JsonArray
            else -> null
        } ?: return MergeResult.Error("This file is not a favorites export.")
        val have = list.mapTo(HashSet()) { it.id }
        val fresh = ArrayList<FavSnapshot>()
        var duplicates = 0
        var invalid = 0
        for (x in arr) {
            val f = fromJson(x)
            when {
                f == null -> invalid++
                !have.add(f.id) -> duplicates++
                else -> fresh += f
            }
        }
        val all = (list + fresh).withIndex().sortedWith(compareByDescending<IndexedValue<FavSnapshot>> { it.value.addedAt }.thenBy { it.index }).map { it.value }
        return MergeResult.Ok(all.take(MAX), fresh.size, duplicates, invalid, capped = all.size > MAX)
    }

    /** Undo of a removal: back in its old place (the list is ordered by added time). */
    fun restore(list: List<FavSnapshot>, snap: FavSnapshot): List<FavSnapshot> {
        val r = merge(list, JsonArray(listOf(toJson(snap))))
        return if (r is MergeResult.Ok && r.added > 0) r.list else list
    }

    /** The export file's content (favExport): the same shape the web app writes. */
    fun export(list: List<FavSnapshot>, nowMs: Long): JsonObject = buildJsonObject {
        put("app", "we-browser")
        put("version", 1)
        put("exported_at", Instant.ofEpochMilli(nowMs).toString())
        put("favorites", JsonArray(list.map { toJson(it) }))
    }

    /** "12 added, 3 already present, 1 skipped." */
    fun importMessage(r: MergeResult): String = when (r) {
        is MergeResult.Error -> r.message
        is MergeResult.Ok -> buildString {
            append("${r.added} added, ${r.duplicates} already present, ${r.invalid} skipped.")
            if (r.capped) append(" Favorites are capped at $MAX; the oldest were left out.")
        }
    }
}
