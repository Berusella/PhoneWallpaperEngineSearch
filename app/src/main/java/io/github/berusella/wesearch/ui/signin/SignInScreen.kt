package io.github.berusella.wesearch.ui.signin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.steam.CodeKind
import io.github.berusella.wesearch.steam.SessionState
import io.github.berusella.wesearch.ui.TopBar
import io.github.berusella.wesearch.ui.components.BusyLine
import io.github.berusella.wesearch.ui.components.CheckRow
import io.github.berusella.wesearch.ui.components.NoteBlock
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeTextField
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType

const val SIGNIN_USER_TAG = "signin-user"
const val SIGNIN_PASSWORD_TAG = "signin-password"
const val SIGNIN_SUBMIT_TAG = "signin-submit"

/** What the sign-in screen can ask for. */
class SignInActions(
    val signIn: (username: String, password: CharArray, preferCode: Boolean) -> Unit = { _, _, _ -> },
    val submitCode: (String) -> Unit = {},
    val cancel: () -> Unit = {},
    val useCodeInstead: () -> Unit = {},
    val openSteamApp: () -> Unit = {},
    val retrySavedLogin: () -> Unit = {},
    val signOut: () -> Unit = {},
    val onBack: () -> Unit = {},
)

/**
 * The form state lives with the caller (a screen on the back stack), so going from the
 * approval wait back to the form keeps what was typed. The password is never saved to a
 * bundle; it is cleared whenever an attempt ends, however it ends (signed in, wrong password,
 * cancelled, failed), so the typed text doesn't stay in memory for the life of the screen.
 */
class SignInForm {
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var preferCode by mutableStateOf(false)
    var showPassword by mutableStateOf(false)

    private var wasSigningIn = false

    /**
     * The password for one attempt, taken out of the form: the connection gets its own char
     * array (wiped when the attempt ends) and the field is emptied at once, so no copy of the
     * typed text stays in Compose state while the attempt runs or after it.
     */
    fun takePassword(): CharArray {
        val chars = password.toCharArray()
        password = ""
        showPassword = false
        return chars
    }

    /** Feed every value of the connection's signingIn flag: the end of an attempt clears the password. */
    fun onSigningIn(signingIn: Boolean) {
        if (wasSigningIn && !signingIn) {
            password = ""
            showPassword = false
        }
        wasSigningIn = signingIn
    }
}

/**
 * Sign in to Steam, as a full screen (opened from Settings, Downloads or the "Sign in again"
 * banner). One step at a time: username and password, then the Steam Guard approval in the
 * Steam app or a code, then done (the caller closes the screen when [session] is signed in).
 * [expiredReason]: the saved login was rejected; said once above the form.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SignInScreen(
    session: SessionState,
    signingIn: Boolean,
    actions: SignInActions,
    form: SignInForm = remember { SignInForm() },
    expiredReason: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(WeColors.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
    ) {
        TopBar("Sign in to Steam", onBack = actions.onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = WeSpacing.section, vertical = WeSpacing.section),
            verticalArrangement = Arrangement.spacedBy(WeSpacing.row),
        ) {
            when (session) {
                is SessionState.SignedOut -> Form(session.notice ?: expiredReason, signingIn, form, actions)
                is SessionState.Working -> {
                    BusyLine(session.step)
                    if (session.interactive) Buttons { WeButton("Cancel", onClick = actions.cancel, kind = WeButtonKind.QUIET) }
                }
                is SessionState.AwaitingApproval -> Approval(session, actions)
                is SessionState.AwaitingCode -> Code(session, actions)
                is SessionState.SignedIn -> {
                    Text("Signed in", style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
                    Text("Downloads can start now.", style = WeType.body, color = WeColors.text2)
                    Buttons { WeButton("Done", onClick = actions.onBack, kind = WeButtonKind.PRIMARY) }
                }
                is SessionState.Offline -> {
                    NoteBlock(session.message)
                    Buttons {
                        WeButton("Retry", onClick = actions.retrySavedLogin, kind = WeButtonKind.PRIMARY)
                        WeButton("Sign out", onClick = actions.signOut, kind = WeButtonKind.DANGER)
                    }
                }
            }
        }
    }
}

@Composable
private fun Form(notice: String?, signingIn: Boolean, form: SignInForm, actions: SignInActions) {
    if (notice != null) NoteBlock(notice)
    val canSubmit = !signingIn && form.username.isNotBlank() && form.password.isNotEmpty()
    val submit = {
        if (canSubmit) actions.signIn(form.username, form.takePassword(), form.preferCode)
    }
    WeTextField(
        value = form.username,
        onValueChange = { form.username = it.take(64) },
        label = "Steam account name",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Next),
        tag = SIGNIN_USER_TAG,
    )
    WeTextField(
        value = form.password,
        onValueChange = { form.password = it.take(128) },
        label = "Password",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        visualTransformation = if (form.showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        tag = SIGNIN_PASSWORD_TAG,
        trailing = {
            WeButton(
                if (form.showPassword) "Hide" else "Show",
                onClick = { form.showPassword = !form.showPassword },
                kind = WeButtonKind.TEXT,
                description = if (form.showPassword) "Hide the password" else "Show the password",
            )
        },
    )
    CheckRow("Type a Steam Guard code instead of approving in the Steam app", form.preferCode, { form.preferCode = it })
    WeButton(
        "Sign in", onClick = submit, kind = WeButtonKind.PRIMARY, enabled = canSubmit,
        modifier = Modifier.fillMaxWidth().testTag(SIGNIN_SUBMIT_TAG),
    )
    Text(
        "Your password goes only to Steam. The app keeps the sign-in token Steam returns, encrypted with a key " +
            "in the Android Keystore, so next time no password is needed.",
        style = WeType.body, color = WeColors.text2,
    )
}

@Composable
private fun Approval(session: SessionState.AwaitingApproval, actions: SignInActions) {
    if (session.emailLink) {
        Text("Allow the sign-in from Steam's email", style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
        Text("Steam sent you an email. Open the link in it to allow this sign-in, then come back here.", style = WeType.body, color = WeColors.text)
        BusyLine("Waiting for confirmation")
    } else {
        Text("Approve the sign-in in the Steam app", style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
        Text(
            "Open the Steam app on this phone and approve the request, then come back here. The app keeps waiting " +
                "in the background, and a notification shows that it is still running.",
            style = WeType.body, color = WeColors.text,
        )
        BusyLine("Waiting for approval")
        WeButton("Open the Steam app", onClick = actions.openSteamApp, kind = WeButtonKind.PRIMARY, modifier = Modifier.fillMaxWidth())
    }
    Buttons {
        if (session.codeKind != null) WeButton("Use a code instead", onClick = actions.useCodeInstead, kind = WeButtonKind.QUIET)
        WeButton("Cancel", onClick = actions.cancel, kind = WeButtonKind.QUIET)
    }
}

@Composable
private fun Code(session: SessionState.AwaitingCode, actions: SignInActions) {
    var code by remember(session) { mutableStateOf("") }
    val what = when (session.kind) {
        CodeKind.DEVICE -> "Enter the Steam Guard code shown in the Steam app."
        CodeKind.EMAIL -> "Enter the Steam Guard code Steam sent to your email" +
            (session.emailHint?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") + "."
    }
    Text("Steam Guard code", style = WeType.title, color = WeColors.text, modifier = Modifier.semantics { heading() })
    Text(what, style = WeType.body, color = WeColors.text)
    val wrong = if (!session.previousWrong) null else if (session.kind == CodeKind.EMAIL) {
        "That code was not accepted. Use the code from the newest email from Steam."
    } else {
        "That code was not accepted. Wait for a new code in the Steam app and try again."
    }
    val ok = code.length >= 4
    WeTextField(
        value = code,
        onValueChange = { code = it.trim().take(12) },
        label = "Code",
        error = wrong,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Ascii,
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { if (ok) actions.submitCode(code) }),
    )
    WeButton("Submit code", onClick = { actions.submitCode(code) }, kind = WeButtonKind.PRIMARY, enabled = ok, modifier = Modifier.fillMaxWidth())
    Buttons { WeButton("Cancel", onClick = actions.cancel, kind = WeButtonKind.QUIET) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
        verticalArrangement = Arrangement.spacedBy(WeSpacing.gutter),
    ) { content() }
}
