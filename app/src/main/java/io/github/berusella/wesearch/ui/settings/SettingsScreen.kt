package io.github.berusella.wesearch.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.download.DownloadState
import io.github.berusella.wesearch.download.WorkshopPaths
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.ConnState
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.We

/** Everything Settings can ask for. Implemented by [io.github.berusella.wesearch.ui.MainActivity] on top of the app graph. */
class ScreenActions(
    val signIn: (username: String, password: CharArray, preferCode: Boolean) -> Unit,
    val submitCode: (String) -> Unit,
    val cancelSignIn: () -> Unit,
    val useCodeInstead: () -> Unit,
    val retrySavedLogin: () -> Unit,
    val signOut: () -> Unit,
    val openSteamApp: () -> Unit,
    val openStorageSettings: () -> Unit,
    val startDownload: (Long) -> Unit,
    val cancelDownload: () -> Unit,
    val deleteFolder: (Long) -> Unit,
    val copyLog: () -> Unit,
    val clearLog: () -> Unit,
)

/**
 * Settings: Account (the prototype's proven sign-in flow, moved here unchanged), Storage,
 * Developer (download one item by ID, until the download queue in stage 5) and the log.
 */
@Composable
fun SettingsScreen(
    version: String,
    conn: ConnState,
    session: SessionState,
    download: DownloadState,
    logLines: List<String>,
    lastError: String?,
    signingIn: Boolean,
    storageGranted: Boolean,
    workshopRoot: String,
    actions: ScreenActions,
    onBack: () -> Unit,
) {
    // Form state lives here, above the per-state branches, so going back from the approval
    // screen to the form keeps what was typed. The password is never saved to a bundle.
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var preferCode by rememberSaveable { mutableStateOf(false) }
    var itemText by rememberSaveable { mutableStateOf(WorkshopPaths.DEFAULT_ITEM_ID) }
    LaunchedEffect(session is SessionState.SignedIn) {
        if (session is SessionState.SignedIn) password = ""
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(We.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
    ) {
    TopBar("Settings", onBack = onBack)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = We.section, vertical = We.row),
        verticalArrangement = Arrangement.spacedBy(We.row),
    ) {
        Section("Account") {
            Text(connLine(conn), style = MaterialTheme.typography.bodyMedium, color = We.text2)
            SteamSection(
                session = session,
                username = username, onUsername = { username = it },
                password = password, onPassword = { password = it },
                preferCode = preferCode, onPreferCode = { preferCode = it },
                signingIn = signingIn,
                actions = actions,
            )
        }
        Hairline()

        Section("Storage") {
            Text(workshopRoot, style = We.mono)
            if (storageGranted) {
                Text("All files access: allowed", style = MaterialTheme.typography.bodySmall, color = We.ok)
            } else {
                Text(
                    "Downloads go to the folder above, which Termux also writes to. To create, replace and delete " +
                        "files there, the app needs All files access. On the next screen, turn on " +
                        "\"Allow access to manage all files\", then come back.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                PrimaryButton("Allow all files access", onClick = actions.openStorageSettings)
            }
        }
        Hairline()

        Section("Developer: download by ID") {
            DownloadSection(
                download = download,
                itemText = itemText,
                onItemText = { itemText = it.filter { c -> c.isDigit() }.take(20) },
                signedIn = session is SessionState.SignedIn,
                storageGranted = storageGranted,
                workshopRoot = workshopRoot,
                actions = actions,
            )
        }
        Hairline()

        lastError?.let { Notice(it) }
        LogSection(logLines, actions)
        Text("WE Search $version", style = MaterialTheme.typography.bodySmall, color = We.text2)
    }
    }
}

/** One line about the connection above the account controls. */
private fun connLine(conn: ConnState): String = when (conn) {
    ConnState.Anonymous -> "Connected to Steam without an account. Browsing works; downloads need a sign-in."
    is ConnState.SignedIn -> "Connected to Steam with your account."
    is ConnState.Connecting -> "Connecting to Steam" + if (conn.attempt > 1) " (try ${conn.attempt})" else ""
    is ConnState.Offline -> "Steam can't be reached right now: ${conn.reason}."
    is ConnState.NeedsLogin -> "Browsing works without an account; sign in again to download."
    is ConnState.SigningIn -> "Signing in. Browsing goes on meanwhile."
    ConnState.Disconnected -> "Not connected to Steam."
}

@Composable
private fun SteamSection(
    session: SessionState,
    username: String, onUsername: (String) -> Unit,
    password: String, onPassword: (String) -> Unit,
    preferCode: Boolean, onPreferCode: (Boolean) -> Unit,
    signingIn: Boolean,
    actions: ScreenActions,
) {
    when (session) {
        is SessionState.SignedOut -> {
            session.notice?.let { Notice(it) }
            OutlinedTextField(
                value = username, onValueChange = onUsername,
                label = { Text("Steam username") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password, onValueChange = onPassword,
                label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = We.control44)) {
                Checkbox(checked = preferCode, onCheckedChange = onPreferCode)
                Text(
                    "Type a Steam Guard code instead of approving in the Steam app",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            PrimaryButton(
                "Sign in",
                enabled = !signingIn && username.isNotBlank() && password.isNotEmpty(),
                onClick = { actions.signIn(username, password.toCharArray(), preferCode) },
            )
            Text(
                "Your password goes only to Steam. The app keeps Steam's sign-in token, encrypted with a key " +
                    "held by Android's Keystore, so next time no password is needed.",
                style = MaterialTheme.typography.bodySmall, color = We.text2,
            )
        }

        is SessionState.Working -> {
            Busy(session.step)
            if (session.interactive) TextButton(onClick = actions.cancelSignIn) { Text("Cancel") }
        }

        is SessionState.AwaitingApproval -> {
            if (session.emailLink) {
                Text("Allow the sign-in from Steam's email", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Steam sent you an email. Open the link in it to allow this sign-in, then come back here.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Busy("Waiting for confirmation")
            } else {
                Text("Approve the sign-in in the Steam app", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Open the Steam app on this phone, approve the request, then come back here. " +
                        "Take your time: the app keeps waiting in the background, and a notification shows it is still running.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Busy("Waiting for approval")
                PrimaryButton("Open Steam app", onClick = actions.openSteamApp)
            }
            Row {
                if (session.codeKind != null) TextButton(onClick = actions.useCodeInstead) { Text("Use a code instead") }
                TextButton(onClick = actions.cancelSignIn) { Text("Cancel") }
            }
        }

        is SessionState.AwaitingCode -> {
            var code by remember(session) { mutableStateOf("") }
            val what = when (session.kind) {
                CodeKind.DEVICE -> "Enter the Steam Guard code shown in the Steam app."
                CodeKind.EMAIL -> "Enter the Steam Guard code Steam sent to your email" +
                    (session.emailHint?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") + "."
            }
            Text(what, style = MaterialTheme.typography.bodyMedium)
            if (session.previousWrong) {
                Notice(
                    if (session.kind == CodeKind.EMAIL) "That code was not accepted. Use the code from the newest email from Steam."
                    else "That code was not accepted. Wait for a new code in the Steam app and try again.",
                )
            }
            OutlinedTextField(
                value = code, onValueChange = { code = it.trim().take(12) },
                label = { Text("Steam Guard code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton("Submit code", enabled = code.length >= 4, onClick = { actions.submitCode(code) })
            TextButton(onClick = actions.cancelSignIn) { Text("Cancel") }
        }

        is SessionState.SignedIn -> {
            Text("Signed in · ${session.licenses} licenses", style = MaterialTheme.typography.bodyMedium, color = We.ok)
            TextButton(onClick = actions.signOut) { Text("Sign out", color = We.exc) }
        }

        is SessionState.Offline -> {
            Notice(session.message)
            Row(horizontalArrangement = Arrangement.spacedBy(We.gutter)) {
                PrimaryButton("Retry", onClick = actions.retrySavedLogin)
                TextButton(onClick = actions.signOut) { Text("Sign out", color = We.exc) }
            }
        }
    }
}

@Composable
private fun DownloadSection(
    download: DownloadState,
    itemText: String,
    onItemText: (String) -> Unit,
    signedIn: Boolean,
    storageGranted: Boolean,
    workshopRoot: String,
    actions: ScreenActions,
) {
    val running = download is DownloadState.Running
    val itemId = WorkshopPaths.parseItemId(itemText)
    OutlinedTextField(
        value = itemText, onValueChange = onItemText,
        label = { Text("Workshop item ID (Wallpaper Engine)") }, singleLine = true, enabled = !running,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    Text("$workshopRoot/${itemId ?: "<id>"}", style = We.mono)

    when (download) {
        is DownloadState.Running -> {
            val pct = download.fraction?.let { " · ${(it * 100).toInt()}%" } ?: ""
            Text("Item ${download.itemId}: ${download.stage}$pct", style = MaterialTheme.typography.bodyMedium)
            val f = download.fraction
            if (f != null) {
                LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(3.dp))
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
            }
            OutlinedButton(onClick = actions.cancelDownload, enabled = !download.cancelling, shape = We.radius) {
                Text(if (download.cancelling) "Cancelling" else "Cancel")
            }
        }

        else -> {
            val why = when {
                itemId == null -> "Enter a numeric item ID."
                !signedIn -> "Sign in to Steam first."
                !storageGranted -> "Allow all files access first."
                else -> null
            }
            PrimaryButton("Download", enabled = why == null, onClick = { itemId?.let(actions.startDownload) })
            why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = We.text2) }
        }
    }

    when (download) {
        is DownloadState.Done -> {
            Text(
                "Done: ${WorkshopPaths.describeSize(download.bytes)}, ${download.files} files",
                style = MaterialTheme.typography.bodyMedium, color = We.ok,
            )
            Text(download.dir, style = We.mono)
            TextButton(onClick = { actions.deleteFolder(download.itemId) }) { Text("Delete this folder", color = We.exc) }
        }

        is DownloadState.Failed -> {
            Text("Failed: ${download.reason}", style = MaterialTheme.typography.bodyMedium, color = We.exc)
            Text(download.dir, style = We.mono)
            TextButton(onClick = { actions.deleteFolder(download.itemId) }) { Text("Delete this folder", color = We.exc) }
        }

        else -> Unit
    }
}

@Composable
private fun LogSection(lines: List<String>, actions: ScreenActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Log", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = actions.clearLog) { Text("Clear") }
        PrimaryButton("Copy log", onClick = actions.copyLog)
    }
    Text(
        "Copy log puts everything below on the clipboard, ready to paste. It never contains your password, " +
            "codes or tokens; the account name shows as <account>.",
        style = MaterialTheme.typography.bodySmall, color = We.text2,
    )
    val state = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) state.scrollToItem(lines.lastIndex)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(360.dp)
            .background(We.surface, We.radius)
            .border(1.dp, We.line, We.radius)
            .padding(We.gutter),
    ) {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(lines) { _, line ->
                val color = if (line.contains("ERROR") || line.contains("FAILED")) We.exc else We.text2
                Text(line, style = We.mono, color = color)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(We.gutter)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun Hairline() = HorizontalDivider(thickness = 1.dp, color = We.line)

@Composable
private fun Notice(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = We.text,
        modifier = Modifier
            .fillMaxWidth()
            .background(We.warn.copy(alpha = 0.10f))
            .padding(horizontal = We.row, vertical = We.gutter),
    )
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = We.control44)) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(We.row))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = We.radius,
        modifier = Modifier.heightIn(min = We.control44),
        colors = ButtonDefaults.buttonColors(
            containerColor = We.accent,
            contentColor = We.accentInk,
            disabledContainerColor = We.surface2,
            disabledContentColor = Color(0xFF6B6E75),
        ),
    ) { Text(text) }
}
