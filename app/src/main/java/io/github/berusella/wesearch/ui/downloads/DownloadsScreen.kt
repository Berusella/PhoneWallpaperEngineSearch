@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.berusella.wesearch.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.berusella.wesearch.convert.ConversionsState
import io.github.berusella.wesearch.convert.PhoneState
import io.github.berusella.wesearch.convert.PhoneStates
import io.github.berusella.wesearch.download.LibraryEntry
import io.github.berusella.wesearch.ui.convert.ConvertActions
import io.github.berusella.wesearch.ui.convert.DeleteConvertedDialog
import io.github.berusella.wesearch.ui.convert.PhoneConvertBlock
import io.github.berusella.wesearch.download.LibraryState
import io.github.berusella.wesearch.logic.DownloadJobs
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobState
import io.github.berusella.wesearch.logic.WorkshopIds
import io.github.berusella.wesearch.ui.BarIcon
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.components.DownloadRow
import io.github.berusella.wesearch.ui.components.DownloadRowModel
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.filters.DialogButtons
import io.github.berusella.wesearch.ui.filters.DialogCard
import io.github.berusella.wesearch.ui.filters.DialogTitle
import io.github.berusella.wesearch.ui.images.Thumb
import io.github.berusella.wesearch.ui.images.Thumbnails
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine

const val DL_SECTION_QUEUE_TAG = "dl-section-queue"
const val DL_SECTION_DONE_TAG = "dl-section-done"
const val DL_ADD_FIELD_TAG = "dl-add-field"
const val DL_ADD_BUTTON_TAG = "dl-add"
const val DL_PAUSED_BANNER_TAG = "dl-paused-banner"
const val DL_QUEUE_ROW_TAG = "dl-queue-row"
const val DL_LIB_ROW_TAG = "dl-lib-row"
const val DL_DELETE_CONFIRM_TAG = "dl-delete-confirm"
fun dlDeleteTag(id: Long) = "dl-delete-$id"

enum class DownloadsSection { QUEUE, DOWNLOADED }

/** Everything the Downloads tab shows. */
data class DownloadsUi(
    val jobs: List<Job>,
    val paused: Boolean,
    val library: LibraryState,
    val storageGranted: Boolean,
    val folder: String,
    /** Queued jobs wait for the network or for Steam (stage 6 offline rules). */
    val waiting: Boolean = false,
    /** False while the app-wide "Sign in again" banner shows; one sign-in banner is enough. */
    val pausedBanner: Boolean = true,
    /** Scene conversions: running, queued, finished (quality and notes), failed. */
    val conversions: ConversionsState = ConversionsState(),
)

class DownloadsActions(
    val onSettings: () -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onAllowStorage: () -> Unit = {},
    /** An id parsed from "Add by ID". */
    val onAdd: (Long) -> Unit = {},
    val onCancel: (Long) -> Unit = {},
    val onRetry: (Long) -> Unit = {},
    val onRemove: (Long) -> Unit = {},
    val onClearFinished: () -> Unit = {},
    /** Details for a job (its snapshot shows at once). */
    val onOpenJob: (Job) -> Unit = {},
    /** Details for a folder (marker or project.json data shows at once, also offline). */
    val onOpenEntry: (LibraryEntry) -> Unit = {},
    val onResume: (LibraryEntry) -> Unit = {},
    /** Already confirmed. */
    val onDelete: (LibraryEntry) -> Unit = {},
    val onCopyPath: (String) -> Unit = {},
    val onRescan: () -> Unit = {},
    /** "Convert for phone", "Convert again", "Try again": opens the quality sheet. */
    val onConvert: (LibraryEntry) -> Unit = {},
    val onCancelConvert: (Long) -> Unit = {},
    val onOpenConverted: (PhoneState.Converted) -> Unit = {},
    /** Already confirmed. */
    val onDeleteConverted: (LibraryEntry) -> Unit = {},
)

/**
 * The Downloads tab (DESIGN.md "Downloads"): Queue and Downloaded, each with its count; a
 * banner while the queue waits for a sign-in and one while All files access is off. Rows are
 * separated by hairlines: picture, title, state as icon plus word, figures, a 3 dp bar, the
 * reason in plain words, the path in monospace with Copy, text actions.
 */
@Composable
fun DownloadsScreen(
    ui: DownloadsUi,
    section: DownloadsSection,
    onSection: (DownloadsSection) -> Unit,
    actions: DownloadsActions,
    modifier: Modifier = Modifier,
    /** Screenshots: a row's log opened, the delete dialog shown, text in the Add field. */
    initialExpanded: Set<Long> = emptySet(),
    initialDelete: Long? = null,
    initialAddText: String = "",
) {
    var expanded by remember { mutableStateOf(initialExpanded) }
    var confirmDelete by remember { mutableStateOf(initialDelete) }
    var confirmDeleteConverted by remember { mutableStateOf<Long?>(null) }
    val queue = remember(ui.jobs) { DownloadJobs.sorted(ui.jobs) }
    Column(modifier.fillMaxSize().background(WeColors.bg)) {
        TopBar("Downloads", action = { BarIcon(WeIcons.settings, "Settings", actions.onSettings) })
        SectionTabs(section, onSection, queueCount = queue.size, doneCount = ui.library.items.size)
        LazyColumn(Modifier.fillMaxSize()) {
            if (ui.paused && ui.pausedBanner) item(key = "paused") { PausedBanner(actions.onSignIn) }
            if (!ui.storageGranted) item(key = "storage") { StorageBanner(actions.onAllowStorage) }
            when (section) {
                DownloadsSection.QUEUE -> {
                    item(key = "add") { AddById(initialAddText, actions.onAdd) }
                    val finished = DownloadJobs.finishedCount(queue)
                    if (finished > 0) {
                        item(key = "tools") {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) {
                                WeButton("Clear finished ($finished)", onClick = actions.onClearFinished, kind = WeButtonKind.TEXT)
                            }
                        }
                    }
                    if (queue.isEmpty()) {
                        item(key = "empty") {
                            EmptyState(
                                "Queue empty",
                                "Open a wallpaper and tap Download, or add one by its Workshop ID or link above. " +
                                    "Downloads run one at a time, also in the background.",
                            )
                        }
                    }
                    items(queue, key = { "job-${it.id}" }) { j ->
                        QueueRow(j, ui.paused, ui.waiting, expanded = j.id in expanded, onToggleLog = {
                            expanded = if (j.id in expanded) expanded - j.id else expanded + j.id
                        }, actions = actions)
                    }
                }
                DownloadsSection.DOWNLOADED -> {
                    item(key = "folder") { FolderLine(ui.folder, actions.onRescan) }
                    val lib = ui.library
                    when {
                        !lib.loaded -> item(key = "loading") { EmptyState("Reading the folder", "") }
                        lib.items.isEmpty() -> item(key = "empty") {
                            EmptyState(
                                "Nothing downloaded",
                                lib.problem ?: if (!ui.storageGranted) "Allow All files access to list the wallpapers in this folder."
                                else "Finished downloads appear here with the path to import in the Wallpaper Engine app.",
                            )
                        }
                    }
                    items(lib.items, key = { "lib-${it.id}" }) { e ->
                        val job = ui.jobs.firstOrNull { it.id == e.id }
                        LibraryRow(
                            e, job, PhoneStates.of(e, ui.conversions), actions,
                            onDelete = { confirmDelete = e.id },
                            onDeleteConverted = { confirmDeleteConverted = e.id },
                        )
                    }
                }
            }
            item(key = "end") { Box(Modifier.height(WeSpacing.section)) }
        }
    }
    val convertedTarget = confirmDeleteConverted?.let { id -> ui.library.items.firstOrNull { it.id == id } }
    val convertedPath = convertedTarget?.converted?.path
    if (convertedTarget != null && convertedPath != null) {
        DeleteConvertedDialog(convertedPath, onDismiss = { confirmDeleteConverted = null }, onConfirm = {
            confirmDeleteConverted = null
            actions.onDeleteConverted(convertedTarget)
        })
    }
    val target = confirmDelete?.let { id -> ui.library.items.firstOrNull { it.id == id } }
    if (target != null) {
        DeleteDialog(target, onDismiss = { confirmDelete = null }, onConfirm = {
            confirmDelete = null
            actions.onDelete(target)
        })
    }
}

/** Two text tabs with counts; the selected one in accent with a 2 dp bar (not colour alone). */
@Composable
private fun SectionTabs(section: DownloadsSection, onSection: (DownloadsSection) -> Unit, queueCount: Int, doneCount: Int) {
    Column {
        Row(Modifier.fillMaxWidth().height(WeSpacing.target)) {
            for ((s, label, n, tag) in listOf(
                Quad(DownloadsSection.QUEUE, "Queue", queueCount, DL_SECTION_QUEUE_TAG),
                Quad(DownloadsSection.DOWNLOADED, "Downloaded", doneCount, DL_SECTION_DONE_TAG),
            )) {
                val on = s == section
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Tab) { onSection(s) }
                        .semantics { selected = on }
                        .testTag(tag),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(label, style = if (on) WeType.strong else WeType.label, color = if (on) WeColors.accent else WeColors.text2)
                        Text(n.toString(), style = WeType.captionNum, color = if (on) WeColors.accent else WeColors.text2)
                    }
                    if (on) Box(Modifier.align(Alignment.BottomCenter).width(48.dp).height(2.dp).background(WeColors.accent))
                }
            }
        }
        HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
    }
}

private data class Quad(val s: DownloadsSection, val label: String, val n: Int, val tag: String)

/** Full-width warn banner (10 % tint, no radius): icon, bold lead, text, one text action. */
@Composable
private fun Banner(lead: String, text: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(WeColors.warnTint)
            .padding(start = WeSpacing.row, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) {
        Icon(WeIcons.warning, contentDescription = null, tint = WeColors.warn, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(lead, style = WeType.strong, color = WeColors.text)
            Text(text, style = WeType.body, color = WeColors.text2)
        }
        WeButton(action, onClick = onAction, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
    }
}

@Composable
private fun PausedBanner(onSignIn: () -> Unit) = Banner(
    "Downloads paused",
    "Sign in to Steam. The queue continues by itself afterwards.",
    "Sign in",
    onSignIn,
    Modifier.testTag(DL_PAUSED_BANNER_TAG),
)

@Composable
private fun StorageBanner(onAllow: () -> Unit) = Banner(
    "All files access is off",
    "Downloads and this list need it for Download/WE-Workshop.",
    "Allow",
    onAllow,
)

/** "Add by ID": a Workshop id or a steamcommunity.com link. */
@Composable
private fun AddById(initial: String, onAdd: (Long) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var tried by remember { mutableStateOf(initial.isNotEmpty()) }
    val id = WorkshopIds.parse(text)
    val focus = LocalFocusManager.current
    fun submit() {
        tried = true
        if (id != null) {
            onAdd(id)
            text = ""
            tried = false
            // The keyboard goes away so the new row shows.
            focus.clearFocus()
        }
    }
    Column(Modifier.padding(start = WeSpacing.section, end = WeSpacing.section, top = WeSpacing.row, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter)) {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(300) },
                singleLine = true,
                textStyle = WeType.input.copy(color = WeColors.text),
                cursorBrush = SolidColor(WeColors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier
                    .weight(1f)
                    .height(WeSpacing.target)
                    .testTag(DL_ADD_FIELD_TAG)
                    .semantics { contentDescription = "Workshop ID or link" },
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxSize().background(WeColors.surface2, WeShapes.control).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) Text("Workshop ID or link", style = WeType.input, color = WeColors.text2, maxLines = 1)
                        inner()
                    }
                },
            )
            WeButton("Add", onClick = { submit() }, kind = WeButtonKind.FILLED, modifier = Modifier.testTag(DL_ADD_BUTTON_TAG))
        }
        if (tried && id == null && text.isNotBlank()) {
            Text(
                "Paste a Workshop item ID (digits only) or its steamcommunity.com link.",
                style = WeType.caption, color = WeColors.warn, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun EmptyState(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(WeSpacing.section), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
        if (text.isNotEmpty()) Text(text, style = WeType.body, color = WeColors.text2)
    }
}


@Composable
private fun FolderLine(folder: String, onRescan: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = WeSpacing.section, end = 4.dp, top = 4.dp, bottom = WeSpacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Folder", style = WeType.caption, color = WeColors.text2)
            Text(folder, style = WeType.mono, color = WeColors.text2)
        }
        WeButton("Rescan", onClick = onRescan, kind = WeButtonKind.TEXT)
    }
}

/** The thumbnail of a job: Steam's preview through the resizer, or a flat box. */
@Composable
private fun JobThumb(url: String?) {
    Thumb(url.orEmpty(), Thumbnails.LIST_SIZE, Modifier.fillMaxSize())
}

@Composable
private fun QueueRow(j: Job, paused: Boolean, waiting: Boolean, expanded: Boolean, onToggleLog: () -> Unit, actions: DownloadsActions) {
    val kind = when (j.state) {
        JobState.QUEUED, JobState.RUNNING -> DownloadRowModel.StateKind.ACTIVE
        JobState.DONE -> DownloadRowModel.StateKind.DONE
        JobState.CANCELLED -> DownloadRowModel.StateKind.NEUTRAL
        else -> DownloadRowModel.StateKind.PROBLEM
    }
    val word = when {
        j.state == JobState.QUEUED && paused -> "Queued · paused"
        j.state == JobState.QUEUED && waiting -> "Queued · waiting for a connection"
        else -> DownloadJobs.phaseText(j)
    }
    val meta = buildList {
        j.fileSize?.let { RecordLine.formatBytes(it) }?.takeIf { it.isNotEmpty() }?.let(::add)
        j.type?.let { add(RecordLine.typeLabel(it)) }
        if (j.attempts > 1) add("attempt ${j.attempts}")
    }
    val note = when {
        j.state.active -> j.note
        j.state == JobState.DONE -> j.error // phone note for Web/Application/unknown type
        else -> null
    }
    // A cancel is the user's own choice: its note is plain text, not a warning.
    val error = if (!j.state.active && j.state != JobState.DONE && j.state != JobState.CANCELLED) j.error else null
    DownloadRow(
        DownloadRowModel(
            title = j.title.ifBlank { "Item ${j.id}" },
            state = word,
            stateKind = kind,
            meta = meta,
            progress = if (j.state == JobState.RUNNING && j.progress != null) j.progress / 100f else null,
            error = error,
        ),
        modifier = Modifier.testTag(DL_QUEUE_ROW_TAG),
        image = { JobThumb(j.previewUrl) },
        extra = {
            note?.let { Text(it, style = WeType.caption, color = if (j.state == JobState.DONE) WeColors.warn else WeColors.text2) }
            if (j.state == JobState.CANCELLED) j.error?.let { Text(it, style = WeType.body, color = WeColors.text2) }
            if (j.state == JobState.DONE && j.dir != null) PathLine(j.dir, actions.onCopyPath)
            if (expanded && j.log.isNotEmpty()) LogBox(j.log)
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            when {
                j.state.active -> WeButton(
                    if (j.cancelRequested) "Cancelling" else "Cancel",
                    onClick = { actions.onCancel(j.id) },
                    kind = WeButtonKind.TEXT,
                    enabled = !j.cancelRequested,
                    description = "Cancel ${j.title.ifBlank { "item ${j.id}" }}",
                )
                j.state == JobState.NEEDS_LOGIN -> WeButton("Sign in", onClick = actions.onSignIn, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
                j.state != JobState.DONE -> WeButton("Retry", onClick = { actions.onRetry(j.id) }, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
            }
            if (!j.state.active) WeButton("Remove", onClick = { actions.onRemove(j.id) }, kind = WeButtonKind.TEXT, description = "Remove from the list")
            if (j.log.isNotEmpty() && !j.state.active || expanded) {
                WeButton(if (expanded) "Hide log" else "Log (${j.log.size})", onClick = onToggleLog, kind = WeButtonKind.TEXT)
            }
            WeButton("Details", onClick = { actions.onOpenJob(j) }, kind = WeButtonKind.TEXT, description = "Open item details")
        }
    }
}

@Composable
private fun LogBox(lines: List<String>) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .background(WeColors.surface, WeShapes.control)
            .padding(WeSpacing.gutter),
    ) {
        for (l in lines.takeLast(12)) Text(l, style = WeType.mono, color = WeColors.text2)
    }
}

/** The path in monospace (wraps anywhere, never cut) with Copy. */
@Composable
private fun PathLine(path: String, onCopy: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(path, style = WeType.mono, color = WeColors.text2, modifier = Modifier.weight(1f))
        WeButton("Copy", onClick = { onCopy(path) }, kind = WeButtonKind.TEXT, description = "Copy path")
    }
}

@Composable
private fun LibraryRow(
    e: LibraryEntry,
    job: Job?,
    phone: PhoneState?,
    actions: DownloadsActions,
    onDelete: () -> Unit,
    onDeleteConverted: () -> Unit,
) {
    val active = job?.state?.active == true
    val (word, kind) = when {
        active -> DownloadJobs.phaseText(job!!) to DownloadRowModel.StateKind.ACTIVE
        e.state == LibraryEntry.State.INCOMPLETE -> "Incomplete" to DownloadRowModel.StateKind.PROBLEM
        else -> "Complete" to DownloadRowModel.StateKind.DONE
    }
    val meta = listOfNotNull(
        e.type?.let { RecordLine.typeLabel(it) },
        RecordLine.formatBytes(e.size).takeIf { it.isNotEmpty() },
        e.completedAt?.let { io.github.berusella.wesearch.logic.DetailText.formatDate(it / 1000) }?.takeIf { it.isNotEmpty() },
    )
    val convertActions = ConvertActions(
        onConvert = { actions.onConvert(e) },
        onCancel = { actions.onCancelConvert(e.id) },
        onOpen = actions.onOpenConverted,
        onDelete = onDeleteConverted,
    )
    DownloadRow(
        DownloadRowModel(title = e.title.ifBlank { "Item ${e.id}" }, state = word, stateKind = kind, meta = meta, progress = null),
        modifier = Modifier.testTag(DL_LIB_ROW_TAG),
        image = { Thumb(e.previewPath.orEmpty(), Thumbnails.LIST_SIZE, Modifier.fillMaxSize()) },
        extra = {
            if (e.state == LibraryEntry.State.FOUND_ON_DISK) Text("Found on disk: downloaded outside this app.", style = WeType.caption, color = WeColors.text2)
            if (e.state == LibraryEntry.State.INCOMPLETE && !active) {
                Text("Not finished. Resume fetches only what is missing.", style = WeType.caption, color = WeColors.text2)
            }
            if (e.mainGuessed) Text("project.json names no wallpaper file, so this shows the largest file.", style = WeType.caption, color = WeColors.warn)
            e.phoneNote?.let { Text(it, style = WeType.caption, color = WeColors.warn) }
            (e.importPath ?: e.dirPath).let { PathLine(it, actions.onCopyPath) }
            // A Scene: the way to the phone (Video rows are imported as they are).
            if (phone != null && !active) PhoneConvertBlock(phone, convertActions, Modifier.padding(top = 4.dp), id = e.id, showActions = false)
        },
    ) {
        // Queued and Converting have Cancel on their state line and no primary action here.
        val sceneActions = !active && (phone is PhoneState.NotConverted || phone is PhoneState.Converted || phone is PhoneState.Failed)
        FlowRow {
            if (sceneActions) {
                // A Scene: its next step as the one visible action, everything else in the menu, so
                // the row stays one line at 360 dp (five text buttons wrapped to three lines).
                io.github.berusella.wesearch.ui.convert.PhoneConvertButtons(phone!!, convertActions)
                if (e.state == LibraryEntry.State.INCOMPLETE) {
                    WeButton("Resume", onClick = { actions.onResume(e) }, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
                }
                val entries = io.github.berusella.wesearch.ui.convert.phoneMenuActions(phone, convertActions)
                    .map { io.github.berusella.wesearch.ui.convert.MenuEntry(it.label, it.onClick, it.danger) } +
                    io.github.berusella.wesearch.ui.convert.MenuEntry("Open details", { actions.onOpenEntry(e) }) +
                    io.github.berusella.wesearch.ui.convert.MenuEntry("Delete download", onDelete, danger = true, tag = dlDeleteTag(e.id))
                io.github.berusella.wesearch.ui.convert.MoreMenu(
                    entries, "More actions for ${e.title.ifBlank { "item ${e.id}" }}",
                    Modifier.testTag(io.github.berusella.wesearch.ui.convert.moreTag(e.id)),
                )
            } else {
                if (e.state == LibraryEntry.State.INCOMPLETE && !active) {
                    WeButton("Resume", onClick = { actions.onResume(e) }, kind = WeButtonKind.TEXT, textColor = WeColors.accent)
                }
                WeButton("Open details", onClick = { actions.onOpenEntry(e) }, kind = WeButtonKind.TEXT)
                if (!active) {
                    WeButton(
                        "Delete", onClick = onDelete, kind = WeButtonKind.DANGER,
                        modifier = Modifier.testTag(dlDeleteTag(e.id)),
                        description = "Delete ${e.title.ifBlank { "item ${e.id}" }}",
                    )
                }
            }
        }
    }
}

@Composable
private fun DeleteDialog(e: LibraryEntry, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        DialogCard(Modifier.padding(horizontal = WeSpacing.section).testTag(DL_DELETE_CONFIRM_TAG)) {
            DialogTitle("Delete “${e.title.ifBlank { "Item ${e.id}" }}”?")
            Text(
                "This removes the whole folder from the phone, including Steam's bookkeeping:",
                style = WeType.body, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter),
            )
            Text(e.dirPath, style = WeType.mono, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter))
            DialogButtons(onCancel = onDismiss) {
                WeButton("Delete", onClick = onConfirm, kind = WeButtonKind.DANGER)
            }
        }
    }
}
