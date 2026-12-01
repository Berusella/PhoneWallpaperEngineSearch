package io.github.berusella.wesearch.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.berusella.wesearch.data.AppSettings
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.components.NoteBlock
import io.github.berusella.wesearch.ui.components.RadioRow
import io.github.berusella.wesearch.ui.components.SwitchRow
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeTextField
import io.github.berusella.wesearch.ui.filters.DialogButtons
import io.github.berusella.wesearch.ui.filters.DialogCard
import io.github.berusella.wesearch.ui.filters.DialogTitle
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import weworkshop.steam.RecordLine

const val SETTINGS_FOLDER_TAG = "settings-folder"
const val SETTINGS_FOLDER_SAVE_TAG = "settings-folder-save"
const val SETTINGS_ANIMATE_TAG = "settings-animate"
const val SETTINGS_SIGNIN_TAG = "settings-signin"
const val SETTINGS_CONVERT_TAG = "settings-convert"

/** Everything Settings shows; plain values, so screenshots drive it with fake data. */
data class SettingsUi(
    val versionName: String,
    val versionCode: Int,
    val conn: ConnState,
    val session: SessionState,
    val signingIn: Boolean,
    /** Downloads queued or running: signing out pauses them. */
    val activeDownloads: Int,
    val storageGranted: Boolean,
    /** The download folder in use and the default one. */
    val folder: String,
    val defaultFolder: String,
    val settings: AppSettings,
    /** Bytes in the image disk cache now; null while unknown. */
    val imageCacheBytes: Long?,
    val logLines: List<String>,
    val lastError: String?,
    /** Where converted Scenes go (Download/WE-Mpkg). */
    val mpkgFolder: String = "/storage/emulated/0/Download/WE-Mpkg",
)

/** What Settings can do. Implemented by MainActivity and AppRoot on top of the app graph. */
class SettingsActions(
    val onBack: () -> Unit = {},
    val openSignIn: () -> Unit = {},
    val signOut: () -> Unit = {},
    val retrySavedLogin: () -> Unit = {},
    val openStorageSettings: () -> Unit = {},
    /** Validates and saves; returns the problem in plain words, or null when saved. */
    val setFolder: (String) -> String? = { null },
    val resetFolder: () -> Unit = {},
    val setImageCacheMb: (Int) -> Unit = {},
    val clearImageCache: () -> Unit = {},
    val setAnimatePreviews: (Boolean) -> Unit = {},
    val setConvertAfterDownload: (Boolean) -> Unit = {},
    val setConvertQuality: (weworkshop.mpkg.Quality) -> Unit = {},
    val copyLog: () -> Unit = {},
    val clearLog: () -> Unit = {},
    val openRepo: () -> Unit = {},
)

const val REPO_URL = "https://github.com/Berusella/PhoneWallpaperEngineSearch"

/**
 * Settings (DESIGN.md: sections split by hairlines, one title size, sentence labels, no cards):
 * Account, Download folder, Scenes on the phone, Images, Previews, Wallpaper Engine on Android
 * (facts), About and log.
 * [folderText]/[folderError]: the folder field's starting text and problem (screenshots).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    ui: SettingsUi,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    folderText: String? = null,
    folderError: String? = null,
    scroll: ScrollState = rememberScrollState(),
) {
    var confirmSignOut by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxSize()
            .background(WeColors.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
    ) {
        TopBar("Settings", onBack = actions.onBack)
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Section("Account") { Account(ui, actions, onSignOut = { if (ui.activeDownloads > 0) confirmSignOut = true else actions.signOut() }) }
            Section("Download folder") { Folder(ui, actions, folderText, folderError) }
            Section("Scenes on the phone") { Scenes(ui, actions) }
            Section("Images") { Images(ui, actions) }
            Section("Previews") {
                SwitchRow("Animate previews", ui.settings.animatePreviews, actions.setAnimatePreviews, tag = SETTINGS_ANIMATE_TAG)
                Help("When on, the detail screen plays an animated preview by itself. One plays at a time; grids always show still pictures.")
            }
            Section("Wallpaper Engine on Android") {
                Fact("Scene wallpapers work on the phone after conversion (built in). Video wallpapers import as they are.")
                Fact("Scenes with heavy effects (for example light rays drawn step by step for every pixel) may run slowly; the converter says so when it finds one.")
                Fact("Not tested yet in converted scenes: scripts (such as clocks), particles, and whether the wallpaper's options can be changed on the phone. The options' saved values are applied.")
                Fact("Web and Application wallpapers do not work.")
                Fact("Playback is silent.")
                Fact("Video above 1920×1088 may stutter or show glitches on phones like this one.")
            }
            Section("About", last = true) { About(ui, actions) }
        }
    }
    if (confirmSignOut) {
        Dialog(onDismissRequest = { confirmSignOut = false }) {
            DialogCard(Modifier.padding(horizontal = WeSpacing.section)) {
                DialogTitle("Sign out of Steam?")
                Text(
                    "${ui.activeDownloads} ${if (ui.activeDownloads == 1) "download" else "downloads"} in the queue will pause " +
                        "until you sign in again. Files already downloaded stay.",
                    style = WeType.body, color = WeColors.text2, modifier = Modifier.padding(end = WeSpacing.gutter),
                )
                DialogButtons(onCancel = { confirmSignOut = false }) {
                    WeButton("Sign out", onClick = {
                        confirmSignOut = false
                        actions.signOut()
                    }, kind = WeButtonKind.DANGER)
                }
            }
        }
    }
}

@Composable
private fun Account(ui: SettingsUi, actions: SettingsActions, onSignOut: () -> Unit) {
    val s = ui.session
    when {
        s is SessionState.SignedIn -> {
            Status("Signed in to Steam", ok = true)
            Help("Downloads use this account. ${s.licenses} licenses.")
            Row2 { WeButton("Sign out", onClick = onSignOut, kind = WeButtonKind.QUIET, textColor = WeColors.exc) }
        }
        s is SessionState.Offline -> {
            Status("Signed in, not connected")
            NoteBlock(s.message)
            Row2 {
                WeButton("Retry", onClick = actions.retrySavedLogin, kind = WeButtonKind.FILLED)
                WeButton("Sign out", onClick = onSignOut, kind = WeButtonKind.QUIET, textColor = WeColors.exc)
            }
        }
        ui.signingIn || s is SessionState.Working || s is SessionState.AwaitingApproval || s is SessionState.AwaitingCode -> {
            Status("Signing in")
            Row2 { WeButton("Continue signing in", onClick = actions.openSignIn, kind = WeButtonKind.FILLED) }
        }
        else -> {
            Status("Not signed in")
            (s as? SessionState.SignedOut)?.notice?.let { NoteBlock(it) }
            Help("Browsing works without an account. Downloads need a Steam account that owns Wallpaper Engine.")
            Row2 {
                WeButton("Sign in", onClick = actions.openSignIn, kind = WeButtonKind.PRIMARY, modifier = Modifier.testTag(SETTINGS_SIGNIN_TAG))
            }
        }
    }
    connLine(ui.conn)?.let { Help(it) }
}

/** One line about the connection, only when it says something the status above doesn't. */
private fun connLine(conn: ConnState): String? = when (conn) {
    is ConnState.Connecting -> "Connecting to Steam" + if (conn.attempt > 1) " (try ${conn.attempt})." else "."
    is ConnState.Offline -> "Steam can't be reached right now (${conn.reason}). The app keeps trying."
    else -> null
}

@Composable
private fun Folder(ui: SettingsUi, actions: SettingsActions, folderText: String?, folderError: String?) {
    val focus = LocalFocusManager.current
    var text by rememberSaveable(ui.folder) { mutableStateOf(folderText ?: ui.folder) }
    var error by remember(ui.folder) { mutableStateOf(folderError) }
    val changed = text.trim() != ui.folder
    val save = {
        focus.clearFocus()
        error = actions.setFolder(text)
    }
    WeTextField(
        value = text,
        onValueChange = {
            text = it.take(1024)
            error = null
        },
        label = "Folder",
        mono = true,
        error = error,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (changed) save() }),
        tag = SETTINGS_FOLDER_TAG,
    )
    Row2 {
        WeButton("Save", onClick = save, kind = WeButtonKind.FILLED, enabled = changed, modifier = Modifier.testTag(SETTINGS_FOLDER_SAVE_TAG))
        if (ui.folder != ui.defaultFolder || text.trim() != ui.defaultFolder) {
            WeButton("Reset to default", onClick = {
                focus.clearFocus()
                error = null
                text = ui.defaultFolder
                actions.resetFolder()
            }, kind = WeButtonKind.QUIET)
        }
    }
    Help("A folder in shared storage. Changing it never moves or deletes files already downloaded; a download that is running finishes in the old folder.")
    Help("Downloads run one at a time.")
    if (ui.storageGranted) {
        Status("All files access is on", ok = true)
    } else {
        Status("All files access is off")
        Help("The app needs it to create, replace and delete files in this folder.")
        Row2 { WeButton("Allow all files access", onClick = actions.openStorageSettings, kind = WeButtonKind.FILLED) }
    }
}

/**
 * Scenes on the phone: the official Android app imports only .mpkg packages, so a downloaded
 * Scene is converted (by default right after its download) at the chosen size.
 */
@Composable
private fun Scenes(ui: SettingsUi, actions: SettingsActions) {
    SwitchRow("Convert scenes after download", ui.settings.convertAfterDownload, actions.setConvertAfterDownload, tag = SETTINGS_CONVERT_TAG)
    Help("Wallpaper Engine on the phone can't use a downloaded Scene as it is; it imports the converted file.")
    Text("Size", style = WeType.body, color = WeColors.text2)
    Column(Modifier.selectableGroup().offset(x = (-12).dp)) {
        for (q in weworkshop.mpkg.Quality.entries) {
            RadioRow(
                when (q) {
                    weworkshop.mpkg.Quality.AUTO -> "Auto (fits this screen)"
                    weworkshop.mpkg.Quality.ORIGINAL -> "Original"
                    weworkshop.mpkg.Quality.HALF -> "Half"
                    weworkshop.mpkg.Quality.QUARTER -> "Quarter"
                },
                ui.settings.quality == q,
                onClick = { actions.setConvertQuality(q) },
            )
        }
    }
    Help("Auto keeps the biggest picture at least as large as the screen. Smaller sizes use less memory and play more smoothly.")
    Text("Saved to", style = WeType.body, color = WeColors.text2)
    Text(ui.mpkgFolder, style = WeType.mono, color = WeColors.text)
    Help("For your own use. Wallpaper Engine normally converts scenes on a PC and only for wallpapers whose authors allowed mobile use.")
}

@Composable
private fun Images(ui: SettingsUi, actions: SettingsActions) {
    Text("Cache size", style = WeType.body, color = WeColors.text2)
    // The radio's 44 dp target has its circle inset; pull it to the section's edge.
    Column(Modifier.selectableGroup().offset(x = (-12).dp)) {
        for (mb in AppSettings.IMAGE_CACHE_CHOICES) {
            RadioRow("$mb MB", ui.settings.imageCacheMb == mb, onClick = { actions.setImageCacheMb(mb) })
        }
    }
    Help("A new size applies the next time the app starts.")
    val used = ui.imageCacheBytes?.let { if (it <= 0) "Empty" else "${RecordLine.formatBytes(it)} used" } ?: "Checking…"
    Row2(verticalCenter = true) {
        Text(used, style = WeType.bodyNum, color = WeColors.text)
        WeButton("Clear", onClick = actions.clearImageCache, kind = WeButtonKind.QUIET, enabled = (ui.imageCacheBytes ?: 0) > 0)
    }
}

@Composable
private fun About(ui: SettingsUi, actions: SettingsActions) {
    Text("WE Search ${ui.versionName} (build ${ui.versionCode})", style = WeType.bodyNum, color = WeColors.text)
    Row2 { WeButton("Source code on GitHub", onClick = actions.openRepo, kind = WeButtonKind.QUIET) }
    ui.lastError?.let { NoteBlock(it) }
    Text("Log", style = WeType.title, color = WeColors.text, modifier = Modifier.padding(top = WeSpacing.gutter).semantics { heading() })
    Help("Copy log puts the lines below on the clipboard. It never contains your password, codes or tokens; the account name shows as <account>.")
    Row2 {
        WeButton("Copy log", onClick = actions.copyLog, kind = WeButtonKind.FILLED)
        WeButton("Clear", onClick = actions.clearLog, kind = WeButtonKind.TEXT)
    }
    val state = rememberLazyListState()
    LaunchedEffect(ui.logLines.size) { if (ui.logLines.isNotEmpty()) state.scrollToItem(ui.logLines.lastIndex) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(240.dp)
            .background(WeColors.surface)
            .padding(WeSpacing.gutter),
    ) {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
            items(ui.logLines) { line ->
                val color = if (line.contains("ERROR") || line.contains("FAILED")) WeColors.exc else WeColors.text2
                Text(line, style = WeType.mono, color = color)
            }
        }
    }
}

/** A section: title, its rows, a hairline below (none after the last). */
@Composable
private fun Section(title: String, last: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = WeSpacing.section, vertical = WeSpacing.row),
        verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) {
        Text(title, style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
        content()
    }
    if (!last) HorizontalDivider(thickness = WeSpacing.hairline, color = WeColors.line)
}

@Composable
private fun Status(text: String, ok: Boolean = false) {
    Text(text, style = WeType.strong, color = if (ok) WeColors.ok else WeColors.text)
}

@Composable
private fun Help(text: String) {
    Text(text, style = WeType.body, color = WeColors.text2)
}

@Composable
private fun Fact(text: String) {
    Text("· $text", style = WeType.body, color = WeColors.text)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Row2(verticalCenter: Boolean = false, content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
        verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
        itemVerticalAlignment = if (verticalCenter) androidx.compose.ui.Alignment.CenterVertically else androidx.compose.ui.Alignment.Top,
    ) { content() }
}

/** What the activity provides for Settings and the sign-in screen (Steam calls, intents, the clipboard). */
class ScreenActions(
    val signIn: (username: String, password: CharArray, preferCode: Boolean) -> Unit,
    val submitCode: (String) -> Unit,
    val cancelSignIn: () -> Unit,
    val useCodeInstead: () -> Unit,
    val retrySavedLogin: () -> Unit,
    val signOut: () -> Unit,
    val openSteamApp: () -> Unit,
    val openStorageSettings: () -> Unit,
    val copyLog: () -> Unit,
    val clearLog: () -> Unit,
    val openRepo: () -> Unit = {},
)
