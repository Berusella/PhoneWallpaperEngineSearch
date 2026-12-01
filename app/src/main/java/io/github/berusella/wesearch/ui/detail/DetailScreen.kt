package io.github.berusella.wesearch.ui.detail

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.berusella.wesearch.download.DlButton
import io.github.berusella.wesearch.logic.BbCode
import io.github.berusella.wesearch.logic.DetailText
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.components.BbBlock
import io.github.berusella.wesearch.ui.components.BbBlocksView
import io.github.berusella.wesearch.ui.components.BbRender
import io.github.berusella.wesearch.ui.components.WarningNote
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.logic.LinkDecision
import io.github.berusella.wesearch.logic.LinkSafety
import io.github.berusella.wesearch.ui.filters.DialogButtons
import io.github.berusella.wesearch.ui.filters.DialogCard
import io.github.berusella.wesearch.ui.filters.DialogTitle
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine
import weworkshop.steam.WorkshopItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everything the detail screen can ask for; AppRoot wires it to the app graph and the activity. */
class DetailActions(
    val onBack: () -> Unit = {},
    val onFavorite: (WorkshopItem) -> Unit = {},
    val onOpenSteam: (Long) -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onTag: (String) -> Unit = {},
    val onOpenItem: (Long) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRemoveFavorite: (Long) -> Unit = {},
    val onDownload: (WorkshopItem) -> Unit = {},
    val onCancelDownload: (Long) -> Unit = {},
    val onCopyPath: (String) -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onAllowStorage: () -> Unit = {},
    val onShowDownloads: () -> Unit = {},
    /** A downloaded Scene: convert it for the phone, cancel, open, delete the converted file. */
    val convert: io.github.berusella.wesearch.ui.convert.ConvertActions = io.github.berusella.wesearch.ui.convert.ConvertActions(),
)

const val DETAIL_SCROLL_TAG = "detail-scroll"
const val DETAIL_TITLE_TAG = "detail-title"
const val DETAIL_FAVORITE_TAG = "detail-favorite"
const val DETAIL_DESCRIPTION_TAG = "detail-description"
const val DETAIL_DESCRIPTION_LOADED_TAG = "detail-description-loaded"
const val DETAIL_TABLE_TAG = "detail-table"
const val DETAIL_TAGS_TAG = "detail-tags"

/**
 * The item as a full screen (detail.js order after its review): pictures, title, the facts that
 * decide a download, warnings only, the Download box, Favorite and Open on Steam, then neutral
 * notes, related items, the Details table, tags (tap: filter Browse) and the description
 * (BBCode, collapsed with Show more). The bar's title appears once the title has scrolled away.
 * Stateless apart from what is purely visual, so screenshots drive it with fake data.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    ui: DetailUi,
    favorite: Boolean,
    download: DlButton,
    actions: DetailActions,
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    initialExpanded: Boolean = false,
    initialConfirm: Boolean = false,
    gifPages: Set<Int>? = null,
    /** No connection: what the list knew stays, the description waits (one line, no error box). */
    offline: Boolean = false,
    /** Settings, "Animate previews": an animated preview plays by itself. */
    animatePreviews: Boolean = false,
    /** What each preview turned out to be (screenshots fill it in; see [PreviewPager]). */
    previewMotion: SnapshotStateMap<String, PreviewMotion> = remember { mutableStateMapOf() },
    /** A downloaded Scene's conversion for the phone (null for anything else). */
    phone: io.github.berusella.wesearch.convert.PhoneState? = null,
) {
    val item = ui.item
    var titleBottom by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val barTitle by remember { derivedStateOf { scroll.value > titleBottom } }
    var confirm by remember { mutableStateOf(initialConfirm) }

    Column(
        modifier
            .fillMaxSize()
            .background(WeColors.bg)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        TopBar(if (barTitle) item?.title.orEmpty() else "", onBack = actions.onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .testTag(DETAIL_SCROLL_TAG),
        ) {
            if (item == null) {
                NoInstantData(ui, actions)
            } else {
                Body(ui, item, favorite, download, actions, initialExpanded, gifPages, offline, animatePreviews, previewMotion, phone, onTitleBottom = { titleBottom = it }, onConfirm = { confirm = true })
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    if (confirm && item != null) {
        ConfirmDialog(item, onDismiss = { confirm = false }, onConfirm = {
            confirm = false
            actions.onDownload(item)
        })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Body(
    ui: DetailUi,
    item: WorkshopItem,
    favorite: Boolean,
    download: DlButton,
    actions: DetailActions,
    initialExpanded: Boolean,
    gifPages: Set<Int>?,
    offline: Boolean,
    animatePreviews: Boolean,
    previewMotion: SnapshotStateMap<String, PreviewMotion>,
    phone: io.github.berusella.wesearch.convert.PhoneState?,
    onTitleBottom: (Int) -> Unit,
    onConfirm: () -> Unit,
) {
    val pad = Modifier.padding(horizontal = WeSpacing.section)
    Column(Modifier.fillMaxWidth()) {
            val previews = DetailText.previewImages(item)
            PreviewPager(previews, Modifier.fillMaxWidth().aspectRatio(4f / 3f), gifPages, autoPlay = animatePreviews, motion = previewMotion)
            // A Scene or Video whose main preview is a still picture: say so, so it doesn't read as broken.
            if (DetailText.saysStillPreview(item.type) && previews.isNotEmpty() && previewMotion[previews[0]] == PreviewMotion.STILL) {
                Text(
                    "This preview is a still image.",
                    style = WeType.body, color = WeColors.text2,
                    modifier = pad.padding(top = WeSpacing.gutter).testTag(DETAIL_STILL_NOTE_TAG),
                )
            }
            Text(
                item.title.ifBlank { "Untitled" },
                style = WeType.title,
                color = WeColors.text,
                modifier = pad
                    .padding(top = WeSpacing.row)
                    .fillMaxWidth()
                    .onGloballyPositioned { onTitleBottom((it.positionInParent().y + it.size.height).toInt()) }
                    .semantics { heading() }
                    .testTag(DETAIL_TITLE_TAG),
            )
            FactsStrip(DetailText.facts(item), pad.padding(top = 6.dp))
            val notes = DetailText.notes(item)
            for (n in notes.warnings) WarningNote(n.text, pad, lead = n.lead)
            val waitsForNetwork = offline && ui.full == null && ui.status != DetailStatus.NOT_FOUND
            when {
                waitsForNetwork -> OfflineLine(actions.onRetry, pad)
                ui.status == DetailStatus.ERROR -> StatusBox("Couldn't load the details", ui.error ?: "Something went wrong.", pad) {
                    WeButton("Retry", onClick = actions.onRetry, kind = WeButtonKind.FILLED)
                }
                ui.status == DetailStatus.NOT_FOUND -> NotFoundBox(ui.id, favorite, actions, pad)
                else -> Unit
            }
            if (ui.status != DetailStatus.NOT_FOUND) {
                DownloadBox(
                    download,
                    DownloadBoxActions(
                        onDownload = { if (DetailText.needsDownloadConfirm(item)) onConfirm() else actions.onDownload(item) },
                        onCancel = { actions.onCancelDownload(item.id) },
                        onCopyPath = actions.onCopyPath,
                        onSignIn = actions.onSignIn,
                        onAllowStorage = actions.onAllowStorage,
                        onShowDownloads = actions.onShowDownloads,
                        convert = actions.convert,
                    ),
                    pad.padding(top = WeSpacing.row),
                    phone = phone,
                    itemId = item.id,
                )
                Row(pad.padding(top = WeSpacing.gutter).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter)) {
                    WeButton(
                        if (favorite) "Favorited" else "Favorite",
                        onClick = { actions.onFavorite(item) },
                        kind = WeButtonKind.FILLED,
                        icon = if (favorite) WeIcons.heart else WeIcons.heartOutline,
                        description = if (favorite) "Favorited. Remove from favorites" else "Add to favorites",
                        modifier = Modifier.weight(1f).testTag(DETAIL_FAVORITE_TAG),
                    )
                    WeButton(
                        "Open on Steam",
                        onClick = { actions.onOpenSteam(item.id) },
                        kind = WeButtonKind.QUIET,
                        // No icon: at 1.3x text the label must still fit on one line at 360 dp.
                        modifier = Modifier.weight(1f),
                    )
                }
                for (info in notes.infos) {
                    Text(info, style = WeType.body, color = WeColors.text2, modifier = pad.padding(top = WeSpacing.row))
                }
                for ((childId, label) in DetailText.relatedLabels(item)) {
                    WeButton(label, onClick = { actions.onOpenItem(childId) }, kind = WeButtonKind.QUIET, modifier = pad.padding(top = WeSpacing.gutter).fillMaxWidth())
                }
                for (url in DetailText.previewLinks(item)) {
                    WeButton(
                        "Video preview on YouTube", onClick = { actions.onOpenUrl(url) }, kind = WeButtonKind.QUIET, icon = WeIcons.openInNew,
                        modifier = pad.padding(top = WeSpacing.gutter).fillMaxWidth(),
                    )
                }
                DetailsTable(DetailText.detailRows(item, ui.author, loaded = ui.full != null), pad)
                Tags(item.tags, actions.onTag, pad)
                if (!waitsForNetwork) Description(ui, actions.onOpenUrl, initialExpanded, pad)
            }
    }
}

/** Web and Application items: the warning once more, and a plain choice. */
@Composable
private fun ConfirmDialog(item: WorkshopItem, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val type = item.type ?: "this"
    val first = type.firstOrNull()?.lowercaseChar() ?: ' '
    val article = if (first in "aeiou") "an" else "a"
    Dialog(onDismissRequest = onDismiss) {
        DialogCard(Modifier.padding(horizontal = WeSpacing.section)) {
            DialogTitle("Download $article $type wallpaper?")
            Text(
                (RecordLine.phoneWarning(item.type)?.let { "$it " } ?: "") + "Download it anyway?",
                style = WeType.body, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter),
            )
            DialogButtons(onCancel = onDismiss) {
                WeButton("Download anyway", onClick = onConfirm, kind = WeButtonKind.PRIMARY)
            }
        }
    }
}

const val DETAIL_OFFLINE_TAG = "detail-offline"
const val DETAIL_STILL_NOTE_TAG = "detail-still-note"

/** Offline with only the list's data: one plain line instead of an error box; it loads by itself later. */
@Composable
private fun OfflineLine(onRetry: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().padding(top = 4.dp).testTag(DETAIL_OFFLINE_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) {
        Icon(WeIcons.cloudOff, contentDescription = null, tint = WeColors.text2, modifier = Modifier.size(18.dp))
        Text(
            "Description needs a connection. It loads when the phone is online.",
            style = WeType.body, color = WeColors.text2, modifier = Modifier.weight(1f),
        )
        WeButton("Retry", onClick = onRetry, kind = WeButtonKind.TEXT)
    }
}

/** Opened by id only (a related item): placeholders, or the error or "no longer available". */
@Composable
private fun NoInstantData(ui: DetailUi, actions: DetailActions) {
    val pad = Modifier.padding(horizontal = WeSpacing.section)
    when (ui.status) {
        DetailStatus.NOT_FOUND -> NotFoundBox(ui.id, false, actions, pad.padding(top = WeSpacing.section))
        DetailStatus.ERROR -> StatusBox("Couldn't load the details", ui.error ?: "Something went wrong.", pad.padding(top = WeSpacing.section)) {
            WeButton("Retry", onClick = actions.onRetry, kind = WeButtonKind.PRIMARY)
        }
        else -> Column(Modifier.fillMaxWidth().semantics { contentDescription = "Loading" }) {
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(WeColors.surface2))
            Column(pad.padding(top = WeSpacing.row), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SkeletonLine(0.85f, 16)
                SkeletonLine(0.6f, 12)
                Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(WeSpacing.target).background(WeColors.surface2, WeShapes.control))
                SkeletonLines(4)
            }
        }
    }
}

@Composable
private fun SkeletonLine(fraction: Float, height: Int) {
    Box(Modifier.fillMaxWidth(fraction).height(height.dp).background(WeColors.surface2, WeShapes.tinyMark))
}

@Composable
private fun SkeletonLines(n: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.semantics { contentDescription = "Loading the description" }) {
        repeat(n) { i -> SkeletonLine(if (i == n - 1) 0.55f else 1f, 12) }
    }
}

/** The facts that decide a download, one labelled cell each; cells wrap whole, numbers never split. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactsStrip(facts: List<DetailText.Fact>, modifier: Modifier = Modifier) {
    if (facts.isEmpty()) return
    FlowRow(
        modifier.fillMaxWidth().padding(vertical = 4.dp),
        // 12 dp keeps all five cells (Type, Resolution, Size, Subscribers, Rating) on one row
        // at 360 dp with normal text; larger text wraps whole cells.
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (f in facts) {
            Column(Modifier.semantics(mergeDescendants = true) {
                if (f.warn) stateDescription = "probably not usable on Android"
            }) {
                Text(f.label, style = WeType.caption, color = WeColors.text2, maxLines = 1)
                Text(
                    f.value,
                    style = WeType.bodyNum.copy(fontWeight = WeType.strong.fontWeight),
                    color = if (f.warn) WeColors.warn else WeColors.text,
                    maxLines = 1,
                    softWrap = false,
                    modifier = if (f.warn) Modifier.border(1.dp, WeColors.warn, WeShapes.tinyMark).padding(horizontal = 4.dp) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun StatusBox(title: String, text: String, modifier: Modifier = Modifier, buttons: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().padding(vertical = WeSpacing.row), verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter)) {
        Text(title, style = WeType.title, color = WeColors.text)
        Text(text, style = WeType.body, color = WeColors.text2)
        Row(horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter)) { buttons() }
    }
}

@Composable
private fun NotFoundBox(id: Long, favorite: Boolean, actions: DetailActions, modifier: Modifier) {
    StatusBox(
        "No longer available",
        "Steam no longer lists this item. It was removed or hidden, or it is not a Wallpaper Engine item.",
        modifier,
    ) {
        if (favorite) WeButton("Remove from favorites", onClick = { actions.onRemoveFavorite(id) }, kind = WeButtonKind.DANGER)
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 20.dp)) {
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
        Text(text, style = WeType.strong, color = WeColors.text, modifier = Modifier.padding(top = WeSpacing.row, bottom = 6.dp).semantics { heading() })
    }
}

@Composable
private fun DetailsTable(rows: List<DetailText.Row>, pad: Modifier) {
    if (rows.isEmpty()) return
    SectionTitle("Details", pad)
    Column(pad.fillMaxWidth().testTag(DETAIL_TABLE_TAG)) {
        for (r in rows) {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}) {
                Text(r.label, style = WeType.body, color = WeColors.text2, modifier = Modifier.width(104.dp))
                Text(r.value, style = WeType.bodyNum, color = WeColors.text, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Tag buttons (32 dp face in a 44 dp row): a tap filters Browse by the tag. Unknown tags are plain text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tags(tags: List<String>, onTag: (String) -> Unit, pad: Modifier) {
    val shown = tags.filter { it.isNotBlank() }
    if (shown.isEmpty()) return
    SectionTitle("Tags", pad)
    FlowRow(pad.fillMaxWidth().testTag(DETAIL_TAGS_TAG), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in shown) {
            val key = remember(t) { DetailText.tagKeyFor(t) }
            Box(
                Modifier
                    .height(WeSpacing.target)
                    .clip(WeShapes.control)
                    .then(
                        if (key != null) {
                            Modifier.clickable(role = Role.Button, onClickLabel = "Filter Browse by this tag") { onTag(t) }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .height(32.dp)
                        .border(1.dp, if (key != null) WeColors.lineStrong else Color.Transparent, WeShapes.control)
                        .padding(horizontal = if (key != null) 10.dp else 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        t,
                        style = WeType.body,
                        color = if (key != null) WeColors.text else WeColors.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 280.dp),
                    )
                }
            }
        }
    }
}

const val LINK_CONFIRM_TAG = "link-confirm"

/**
 * Asked before a description link that leaves Steam opens: the real host in large type (what
 * the label said doesn't matter), the full address below it, Cancel and Open.
 */
@Composable
fun LinkConfirmDialog(host: String, url: String, onDismiss: () -> Unit, onOpen: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        DialogCard(Modifier.padding(horizontal = WeSpacing.section).testTag(LINK_CONFIRM_TAG)) {
            DialogTitle("Open a link outside Steam?")
            Text("This link goes to", style = WeType.body, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter))
            Text(host, style = WeType.strong, color = WeColors.text, modifier = Modifier.padding(end = WeSpacing.gutter))
            Text(
                if (url.length > 200) url.take(200) + "\u2026" else url,
                style = WeType.mono, color = WeColors.text2, maxLines = 4, modifier = Modifier.padding(end = WeSpacing.gutter),
            )
            DialogButtons(onCancel = onDismiss) {
                WeButton("Open", onClick = onOpen, kind = WeButtonKind.PRIMARY)
            }
        }
    }
}

/** Descriptions up to this many characters are parsed in composition; longer ones on Dispatchers.Default. */
private const val INLINE_PARSE_MAX = 2_000

/** The description from BBCode; collapsed to about eight lines with a hairline and Show more (no fade). */
@Composable
private fun Description(ui: DetailUi, onOpenUrl: (String) -> Unit, initialExpanded: Boolean, pad: Modifier) {
    val text = ui.full?.full?.description
    if (text == null && ui.status != DetailStatus.LOADING) return
    SectionTitle("Description", pad)
    Column(pad.fillMaxWidth().testTag(DETAIL_DESCRIPTION_TAG)) {
        when {
            text == null -> SkeletonLines(4)
            text.isBlank() -> Text("No description.", style = WeType.body, color = WeColors.text2, modifier = Modifier.testTag(DETAIL_DESCRIPTION_LOADED_TAG))
            else -> {
                // Long descriptions are parsed off the main thread (a hostile one costs regex
                // time); short ones right away, so the screen doesn't flash a skeleton.
                val open by rememberUpdatedState(onOpenUrl)
                // A link that leaves Steam (or whose label shows another address) asks first.
                val pending = remember { mutableStateOf<LinkDecision.Confirm?>(null) }
                val pendingUrl = remember { mutableStateOf("") }
                val onLink: (String, String) -> Unit = { url, label ->
                    when (val d = LinkSafety.decide(url, label)) {
                        LinkDecision.Open -> open(url)
                        is LinkDecision.Confirm -> {
                            pendingUrl.value = url
                            pending.value = d
                        }
                        LinkDecision.Refuse -> Unit
                    }
                }
                val parsed = remember(text) {
                    mutableStateOf(if (text.length <= INLINE_PARSE_MAX) BbRender.blocks(BbCode.parse(text), onLink) else null)
                }
                LaunchedEffect(text) {
                    if (parsed.value == null) parsed.value = withContext(Dispatchers.Default) { BbRender.blocks(BbCode.parse(text), onLink) }
                }
                val b = parsed.value
                if (b == null) SkeletonLines(4) else Collapsible(b, initialExpanded, Modifier.testTag(DETAIL_DESCRIPTION_LOADED_TAG))
                pending.value?.let { c ->
                    LinkConfirmDialog(
                        host = c.host,
                        url = pendingUrl.value,
                        onDismiss = { pending.value = null },
                        onOpen = {
                            pending.value = null
                            open(pendingUrl.value)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Collapsible(blocks: List<BbBlock>, initialExpanded: Boolean, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }
    var overflow by remember(blocks) { mutableStateOf(false) }
    val density = LocalDensity.current
    val maxHeight = with(density) { (WeType.body.lineHeight * 8).toDp() }
    val maxPx = with(density) { maxHeight.roundToPx() }
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (expanded) Modifier else Modifier.heightIn(max = maxHeight).clipToBounds()),
        ) {
            BbBlocksView(
                blocks,
                Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Top, unbounded = true)
                    .onSizeChanged { overflow = it.height > maxPx + 4 },
            )
        }
        if (overflow) {
            if (!expanded) HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
            WeButton(
                if (expanded) "Show less" else "Show more",
                onClick = { expanded = !expanded },
                kind = WeButtonKind.TEXT,
                textColor = WeColors.accent,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
