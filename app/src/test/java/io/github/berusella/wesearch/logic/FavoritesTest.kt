package io.github.berusella.wesearch.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import weworkshop.steam.WorkshopItem

class FavoritesTest {
    private fun item(id: Long, title: String = "Item $id", preview: String = "https://images.steamusercontent.com/ugc/$id/") = WorkshopItem(
        id = id, title = title, previewUrl = preview, type = "Scene", ageRating = "Everyone", category = "Wallpaper",
        tags = listOf("Scene", "Anime", "1920 x 1080"), fileSize = 12_345_678, subscriptions = 4_321, lifetimeSubscriptions = 5_000,
        favorited = 10, views = 99, score = 0.95f, votesUp = 120, votesDown = 6, timeCreated = 1, timeUpdated = 2,
        creatorId = 0, creatorName = null, shortDescription = "",
    )

    /** A file as the web app's Export writes it (favExport), with the kinds of junk an old or edited file may hold. */
    private val webExport = """
        {"app":"we-browser","version":1,"exported_at":"2026-11-29T20:00:00.000Z","favorites":[
         {"id":"3900000001","title":"Neon harbour","preview_url":"https://images.steamusercontent.com/ugc/1/","type":"Scene",
          "age_rating":"Everyone","category":"Wallpaper","tags":["Scene","Anime"],"score":0.97,"votes_up":18102,
          "votes_down":372,"subscriptions":1084019,"file_size":247733830,"added_at":1764000000000},
         {"id":3900000002,"title":"Numeric id","preview_url":null,"type":"Video","added_at":1765000000000},
         {"id":"3900000001","title":"duplicate in the file"},
         {"id":"abc","title":"bad id"},
         {"id":"-5"},
         {"title":"no id"},
         "a string",
         null,
         {"id":"3900000003","title":"${"x".repeat(400)}","preview_url":"javascript:alert(1)","type":12,
          "tags":["ok", 5, null, "${"t".repeat(80)}"],"score":"0.5","added_at":"soon"}
        ]}
    """.trimIndent()

    @Test
    fun snapshotKeepsTheWebFieldsAndLimits() {
        val f = Favorites.fromJson(Json.parseToJsonElement("""{"id":"12","title":"${"x".repeat(400)}","preview_url":"data:x","tags":[${(1..70).joinToString { "\"t$it\"" }}],"score":"high","votes_up":3}"""))!!
        assertEquals("12", f.id)
        assertEquals(300, f.title.length)
        assertNull(f.previewUrl)
        assertEquals(60, f.tags.size)
        assertNull(f.score)
        assertEquals(3.0, f.votesUp!!, 0.0)
        assertEquals(0.0, f.addedAt, 0.0)
        assertNull(Favorites.fromJson(Json.parseToJsonElement("""{"id":"1.5"}""")))
        assertNull(Favorites.fromJson(Json.parseToJsonElement("""{"id":"123456789012345678901"}""")))
        assertEquals("3900000000", Favorites.fromJson(Json.parseToJsonElement("""{"id":3.9e9}"""))!!.id)
        assertNull(Favorites.fromJson(Json.parseToJsonElement("""{"id":true}""")))
    }

    @Test
    fun addPutsNewestFirstAndIgnoresRepeats() {
        var list = emptyList<FavSnapshot>()
        list = Favorites.add(list, item(1), 1000)
        list = Favorites.add(list, item(2), 2000)
        assertEquals(listOf("2", "1"), list.map { it.id })
        assertSame(list, Favorites.add(list, item(1), 3000))
        assertSame(list, Favorites.add(list, item(0), 3000))
        assertEquals(2000.0, list[0].addedAt, 0.0)
        assertTrue(Favorites.has(list, 1))
    }

    @Test
    fun addIsCappedAtTheMaximum() {
        var list = (1..Favorites.MAX).map { Favorites.snapshot(item(it.toLong()), it.toDouble())!! }.reversed()
        list = Favorites.add(list, item(999_999), 1e13.toLong())
        assertEquals(Favorites.MAX, list.size)
        assertEquals("999999", list.first().id)
        assertEquals("2", list.last().id)
    }

    @Test
    fun removeAndRestoreKeepThePlace() {
        var list = listOf(3L, 2L, 1L).map { Favorites.snapshot(item(it), it * 1000.0)!! }
        val removed = Favorites.get(list, 2)!!
        list = Favorites.remove(list, 2)
        assertEquals(listOf("3", "1"), list.map { it.id })
        assertSame(list, Favorites.remove(list, 42))
        list = Favorites.restore(list, removed)
        assertEquals(listOf("3", "2", "1"), list.map { it.id })
    }

    @Test
    fun refreshUpdatesInPlaceAndKeepsTheAddedTime() {
        val list = listOf(Favorites.snapshot(item(1), 5.0)!!, Favorites.snapshot(item(2), 4.0)!!)
        val newer = item(2, title = "Renamed").copy(subscriptions = 9_999)
        val r = Favorites.refresh(list, newer)
        assertEquals("Renamed", r[1].title)
        assertEquals(9_999.0, r[1].subscriptions!!, 0.0)
        assertEquals(4.0, r[1].addedAt, 0.0)
        assertSame(list, Favorites.refresh(list, item(3)))
        assertSame(r, Favorites.refresh(r, newer))
    }

    @Test
    fun importOfAWebExportMergesValidatesAndDeduplicates() {
        val existing = listOf(Favorites.snapshot(item(3900000002), 1_766_000_000_000.0)!!)
        val r = Favorites.merge(existing, Json.parseToJsonElement(webExport)) as Favorites.MergeResult.Ok
        assertEquals(2, r.added) // ...001 and ...003
        assertEquals(2, r.duplicates) // ...002 already a favorite, ...001 twice in the file
        assertEquals(5, r.invalid) // "abc", "-5", no id, a string, null
        assertEquals(listOf("3900000002", "3900000001", "3900000003"), r.list.map { it.id })
        val first = r.list.first { it.id == "3900000001" }
        assertEquals("Neon harbour", first.title)
        assertEquals(1_084_019.0, first.subscriptions!!, 0.0)
        val junk = r.list.first { it.id == "3900000003" }
        assertEquals(300, junk.title.length)
        assertNull(junk.previewUrl)
        assertNull(junk.type)
        assertEquals(listOf("ok", "t".repeat(60)), junk.tags)
        assertNull(junk.score)
        assertEquals(0.0, junk.addedAt, 0.0)
        assertEquals("2 added, 2 already present, 5 skipped.", Favorites.importMessage(r))
    }

    @Test
    fun importAcceptsABareArrayAndRefusesOtherShapes() {
        val r = Favorites.merge(emptyList(), Json.parseToJsonElement("""[{"id":"1"},{"id":"2"}]""")) as Favorites.MergeResult.Ok
        assertEquals(2, r.added)
        for (bad in listOf("""{"favorites":{}}""", """{"app":"x"}""", "42", "\"text\"", "null")) {
            val e = Favorites.merge(emptyList(), Json.parseToJsonElement(bad))
            assertEquals("This file is not a favorites export.", (e as Favorites.MergeResult.Error).message)
        }
    }

    @Test
    fun importIsCapped() {
        val big = JsonArray((1..Favorites.MAX + 10).map { JsonObject(mapOf("id" to JsonPrimitive(it.toString()), "added_at" to JsonPrimitive(it))) })
        val r = Favorites.merge(listOf(Favorites.snapshot(item(999_999_999), 0.0)!!), big) as Favorites.MergeResult.Ok
        assertEquals(Favorites.MAX, r.list.size)
        assertTrue(r.capped)
        assertEquals((Favorites.MAX + 10).toString(), r.list.first().id)
        assertTrue(Favorites.importMessage(r).contains("capped"))
    }

    @Test
    fun exportHasTheWebAppShapeAndRoundTrips() {
        val list = listOf(Favorites.snapshot(item(7), 1_764_000_000_123.0)!!, Favorites.snapshot(item(5), 1_700_000_000_000.0)!!)
        val out = Favorites.export(list, 1_764_460_800_000)
        assertEquals("we-browser", out["app"]!!.jsonPrimitive.content)
        assertEquals("1", out["version"]!!.jsonPrimitive.content)
        assertEquals("2025-11-30T00:00:00Z", out["exported_at"]!!.jsonPrimitive.content)
        val first = out["favorites"]!!.jsonArray[0].jsonObject
        assertEquals("7", first["id"]!!.jsonPrimitive.content)
        assertEquals("1764000000123", first["added_at"]!!.jsonPrimitive.content)
        assertEquals("12345678", first["file_size"]!!.jsonPrimitive.content)
        assertTrue(first.containsKey("preview_url") && first.containsKey("votes_up") && first.containsKey("age_rating"))
        val back = Favorites.merge(emptyList(), Json.parseToJsonElement(out.toString())) as Favorites.MergeResult.Ok
        assertEquals(list, back.list)
    }

    @Test
    fun sanitizeDropsBadEntriesAndRepeats() {
        val s = Favorites.sanitize(Json.parseToJsonElement("""[{"id":"1"},{"id":"1","title":"again"},{"id":"x"},5,{"id":"2"}]"""))
        assertEquals(listOf("1", "2"), s.map { it.id })
        assertEquals("", s[0].title)
        assertTrue(Favorites.sanitize(Json.parseToJsonElement("""{"favorites":[]}""")).isEmpty())
    }

    @Test
    fun snapshotToItemForTilesAndDetail() {
        val f = Favorites.snapshot(item(42), 1.0)!!
        val i = Favorites.toItem(f)
        assertEquals(42L, i.id)
        assertEquals("Item 42", i.title)
        assertEquals(12_345_678L, i.fileSize)
        assertEquals(listOf("Scene", "Anime", "1920 x 1080"), i.tags)
        assertEquals(120L, i.votesUp)
    }

    /** Review 1, B-M1 / D-L1: one item id has one spelling, so the Favorites grid's keys stay unique. */
    @Test
    fun idsAreCanonicalAndZeroIsRefused() {
        val raw = Json.parseToJsonElement("""[{"id":"7","added_at":1},{"id":"07","added_at":1},{"id":7},{"id":"007"},{"id":"0"},{"id":0},{"id":"00"}]""")
        val list = Favorites.sanitize(raw)
        assertEquals(listOf("7"), list.map { it.id })
        assertEquals("123", Favorites.fromJson(Json.parseToJsonElement("""{"id":"0123"}"""))!!.id)
        assertNull(Favorites.fromJson(Json.parseToJsonElement("""{"id":"0"}""")))
        val merged = Favorites.merge(list, Json.parseToJsonElement("""[{"id":"0007"},{"id":"8"}]""")) as Favorites.MergeResult.Ok
        assertEquals(1, merged.added)
        assertEquals(1, merged.duplicates)
        assertEquals(merged.list.size, merged.list.map { it.itemId }.toSet().size)
        assertTrue(Favorites.has(Favorites.sanitize(Json.parseToJsonElement("""[{"id":"0123"}]""")), 123))
    }
}
