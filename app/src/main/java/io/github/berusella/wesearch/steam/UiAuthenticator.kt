package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture

/**
 * Steam Guard through the UI.
 *
 * JavaSteam (AuthSession.pollingWaitForResult) first asks acceptDeviceConfirmation() when
 * Steam offers approval in the Steam mobile app; true means "keep polling until approved".
 * Otherwise, or if that is the only other option, it asks for a code from the app (TOTP) or
 * from email and waits on the returned future, which [submit] completes from the UI.
 *
 * JavaSteam asks again forever after a wrong code; after [maxAttempts] we fail the future
 * with a non-AuthenticationException, which JavaSteam passes up instead of retrying.
 */
class UiAuthenticator(
    private val preferCode: Boolean,
    private val onPrompt: (SessionState) -> Unit,
    private val log: (String) -> Unit,
    private val maxAttempts: Int = 3,
) : IAuthenticator {
    @Volatile private var pending: CompletableFuture<String>? = null
    @Volatile private var attempts = 0

    override fun acceptDeviceConfirmation(): CompletableFuture<Boolean> {
        if (preferCode) {
            log("Steam Guard: Steam offers approval in the Steam app; using a code instead, as chosen")
            return CompletableFuture.completedFuture(false)
        }
        log("Steam Guard: waiting for approval in the Steam mobile app")
        onPrompt(SessionState.AwaitingApproval)
        return CompletableFuture.completedFuture(true)
    }

    override fun getDeviceCode(previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
        ask(CodeKind.DEVICE, null, previousCodeWasIncorrect)

    override fun getEmailCode(email: String?, previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
        ask(CodeKind.EMAIL, email, previousCodeWasIncorrect)

    private fun ask(kind: CodeKind, hint: String?, previousWrong: Boolean): CompletableFuture<String> {
        val what = if (kind == CodeKind.DEVICE) "code from the Steam app" else "code sent by email"
        log("Steam Guard: asking for a $what" + if (previousWrong) " (the previous code was not accepted)" else "")
        val f = CompletableFuture<String>()
        if (++attempts > maxAttempts) {
            f.completeExceptionally(IllegalStateException("too many wrong Steam Guard codes"))
            return f
        }
        pending = f
        onPrompt(SessionState.AwaitingCode(kind, hint, previousWrong))
        return f
    }

    /** Hands a code to JavaSteam. Returns false if no code was being asked for. */
    fun submit(code: String): Boolean {
        val f = pending ?: return false
        pending = null
        log("Steam Guard: code entered, checking it")
        return f.complete(code.trim())
    }

    fun cancel() {
        pending?.completeExceptionally(CancellationException("sign-in cancelled"))
        pending = null
    }
}
