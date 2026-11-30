package io.github.berusella.wesearch.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.components.ActiveChip
import io.github.berusella.wesearch.ui.components.ClearAllChip
import io.github.berusella.wesearch.ui.components.DownloadRow
import io.github.berusella.wesearch.ui.components.DownloadRowModel
import io.github.berusella.wesearch.ui.components.QuickToggle
import io.github.berusella.wesearch.ui.components.RecordLineView
import io.github.berusella.wesearch.ui.components.ThumbPlaceholder
import io.github.berusella.wesearch.ui.components.TriState
import io.github.berusella.wesearch.ui.components.TriStateTagRow
import io.github.berusella.wesearch.ui.components.WarningNote
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WorkshopListRow
import io.github.berusella.wesearch.ui.components.WorkshopTile
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem

/** Fake items covering the awkward cases: long CJK title, portrait video, Web type without votes, too few votes. */
object FakeItems {
    private fun item(
        id: Long, title: String, type: String?, tags: List<String>, size: Long, subs: Long,
        score: Float? = null, up: Long? = null, down: Long? = null,
    ) = WorkshopItem(
        id = id, title = title, previewUrl = "", type = type, ageRating = "Everyone", category = "Wallpaper",
        tags = listOfNotNull(type) + tags, fileSize = size, subscriptions = subs, lifetimeSubscriptions = subs,
        favorited = 0, views = 0, score = score, votesUp = up, votesDown = down, timeCreated = 1725764627,
        timeUpdated = 1795936279, creatorId = 76561190000000001, creatorName = null, shortDescription = "",
    )

    val cjk = item(
        3326873240, "【Time Variation时间变化】Elaina窗旁的伊蕾娜——夜莺Night【魔女之旅】Day Night Gradient",
        "Scene", listOf("3840 x 2160", "Anime"), 247_733_830, 1_084_019, 0.97728f, 18102, 372,
    )
    val portrait = item(
        2717470446, "Rainy Tokyo street at night, slow pan with neon reflections", "Video",
        listOf("Portrait 1080 x 1920"), 34_120_000, 12_345, 0.91f, 760, 60,
    )
    val web = item(3100000001, "Neon clock", "Web", listOf("2560 x 1440"), 3_400_000, 950)
    val fewVotes = item(3100000002, "Lo-fi room", "Scene", listOf("Dynamic resolution"), 120_400_000, 87, 0.8f, 5, 1)

    /** Flat placeholder colours, one per item, so tiles are told apart in the PNGs. */
    val colors = listOf(Color(0xFF3A4656), Color(0xFF52443A), Color(0xFF3B5246), Color(0xFF4B3D57))
}

@Composable
private fun Heading(text: String) {
    Text(text, style = WeType.title, color = WeColors.text, modifier = Modifier.padding(top = WeSpacing.section, bottom = 4.dp))
}

@Composable
private fun Label(text: String) {
    Text(text, style = WeType.caption, color = WeColors.text2, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}

/** Gallery page 1: record lines in each density, grid tiles (3 and 2 columns) and list rows. */
@Composable
fun GalleryItems() {
    val items = listOf(FakeItems.cjk, FakeItems.portrait, FakeItems.web, FakeItems.fewVotes)
    Column(Modifier.fillMaxWidth().background(WeColors.bg)) {
        Column(Modifier.padding(horizontal = WeSpacing.gutter)) {
            Heading("Record line")
            val labels = mapOf(
                RecordLine.Density.G3 to "3-column grid",
                RecordLine.Density.G2 to "2-column grid",
                RecordLine.Density.LIST to "List",
                RecordLine.Density.FACTS to "Detail facts",
            )
            for ((d, label) in labels) {
                Label(label)
                RecordLineView(FakeItems.cjk, d)
            }
            Label("Web, no votes / too few votes")
            RecordLineView(FakeItems.web, RecordLine.Density.LIST)
            RecordLineView(FakeItems.fewVotes, RecordLine.Density.LIST)

            Heading("Grid, 3 columns")
        }
        Row(Modifier.padding(horizontal = WeSpacing.gutter), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0 until 3) {
                WorkshopTile(
                    items[i], RecordLine.Density.G3, favorite = i == 0, downloaded = i == 1, onClick = {}, onFavorite = {},
                    modifier = Modifier.weight(1f),
                    image = { ThumbPlaceholder(Modifier.matchParentSize(), FakeItems.colors[i]) },
                )
            }
        }
        Column(Modifier.padding(horizontal = WeSpacing.gutter)) { Heading("Grid, 2 columns") }
        Row(Modifier.padding(horizontal = WeSpacing.gutter), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in listOf(0, 2)) {
                WorkshopTile(
                    items[i], RecordLine.Density.G2, favorite = false, downloaded = i == 0, onClick = {}, onFavorite = {},
                    modifier = Modifier.weight(1f),
                    image = { ThumbPlaceholder(Modifier.matchParentSize(), FakeItems.colors[i]) },
                )
            }
        }
        Column(Modifier.padding(horizontal = WeSpacing.gutter)) { Heading("List") }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        for (i in listOf(0, 1, 3)) {
            WorkshopListRow(
                items[i], favorite = i == 1, downloaded = i == 0, onClick = {}, onFavorite = {},
                image = { ThumbPlaceholder(Modifier.matchParentSize(), FakeItems.colors[i]) },
            )
        }
    }
}

/** Gallery page 2: tri-state tag rows, quick toggles, chips, buttons, warning notes, download rows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryControls() {
    Column(Modifier.fillMaxWidth().background(WeColors.bg)) {
        Column(Modifier.padding(horizontal = WeSpacing.gutter)) {
            Heading("Tag rows")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    TriStateTagRow("Scene", 1_733_144, TriState.INCLUDE, {})
                    TriStateTagRow("Video", 1_434_662, TriState.OFF, {})
                    TriStateTagRow("Portrait 1080 x 1920", 21_156, TriState.INCLUDE, {})
                }
                Column(Modifier.weight(1f)) {
                    TriStateTagRow("Anime", 859_180, TriState.EXCLUDE, {})
                    TriStateTagRow("Web", 112_121, TriState.OFF, {})
                    TriStateTagRow("Application", null, TriState.OFF, {}, enabled = false)
                }
            }

            Heading("Quick toggles and chips")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickToggle("Mobile", on = false, onClick = {})
                QuickToggle("Portrait", on = true, onClick = {})
                ActiveChip("Scene", excluded = false, onRemove = {})
                ActiveChip("Anime", excluded = true, onRemove = {})
                ActiveChip("Portrait 1080 x 1920", excluded = false, onRemove = {})
                ClearAllChip(onClick = {})
            }

            Heading("Buttons")
            WeButton("Download", onClick = {}, kind = WeButtonKind.PRIMARY, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                WeButton("Sign in", onClick = {}, kind = WeButtonKind.FILLED)
                WeButton("Open on Steam", onClick = {}, kind = WeButtonKind.QUIET)
                WeButton("Copy", onClick = {}, kind = WeButtonKind.TEXT)
                WeButton("Delete", onClick = {}, kind = WeButtonKind.DANGER)
                WeButton("Retry", onClick = {}, kind = WeButtonKind.FILLED, enabled = false)
            }

            Heading("Notes")
            WarningNote(RecordLine.phoneWarning("Web")!!)
            WarningNote("Above 1080p: plays on this phone but may be glitchy (3840 x 2160).")

            Heading("Downloads")
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        DownloadRow(
            DownloadRowModel(
                FakeItems.cjk.title, "Downloading", DownloadRowModel.StateKind.ACTIVE,
                listOf("41.2 MB of 248 MB", "17%"), progress = 0.17f,
            ),
            image = { ThumbPlaceholder(Modifier.matchParentSize(), FakeItems.colors[0]) },
            actions = { WeButton("Cancel", onClick = {}, kind = WeButtonKind.TEXT) },
        )
        DownloadRow(
            DownloadRowModel(
                FakeItems.web.title, "Failed", DownloadRowModel.StateKind.PROBLEM, listOf("3.4 MB"), progress = null,
                error = "Steam doesn't let this account download the item (AccessDenied).",
            ),
            image = { ThumbPlaceholder(Modifier.matchParentSize(), FakeItems.colors[2]) },
            actions = {
                Row {
                    WeButton("Retry", onClick = {}, kind = WeButtonKind.TEXT)
                    WeButton("Remove", onClick = {}, kind = WeButtonKind.DANGER)
                }
            },
        )
        DownloadRow(
            DownloadRowModel(
                FakeItems.portrait.title, "Complete", DownloadRowModel.StateKind.DONE, listOf("34.1 MB", "30 Nov 2026"),
                progress = null, path = "/storage/emulated/0/Download/WE-Workshop/2717470446",
            ),
            image = { ThumbPlaceholder(Modifier.matchParentSize(), FakeItems.colors[1]) },
            actions = { WeButton("Copy path", onClick = {}, kind = WeButtonKind.TEXT) },
        )
    }
}
