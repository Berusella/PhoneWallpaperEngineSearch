package weworkshop.cli

import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import java.io.Console
import java.util.concurrent.CompletableFuture

/**
 * Steam Guard prompts for the terminal.
 *
 * JavaSteam (AuthSession.pollingWaitForResult) first calls acceptDeviceConfirmation() if
 * Steam offers approval in the mobile app; returning true makes it poll until the user taps
 * "approve". Returning false (`login --code`) falls back to the next allowed method, usually
 * a code from the app (TOTP) or from email.
 *
 * JavaSteam re-asks forever on a wrong code. We give up after [maxAttempts] by failing the
 * future with a non-AuthenticationException, which JavaSteam does not swallow.
 */
class ConsoleAuthenticator(
    private val console: Console,
    private val preferCode: Boolean,
    private val maxAttempts: Int = 3,
) : IAuthenticator {
    private var attempts = 0

    override fun acceptDeviceConfirmation(): CompletableFuture<Boolean> {
        if (preferCode) {
            println("Steam offers approval in the Steam mobile app, but --code was given: asking for a code instead.")
            return CompletableFuture.completedFuture(false)
        }
        println()
        println(">>> Open the Steam app on your phone and APPROVE this sign-in.")
        println(">>> Waiting for approval... (Ctrl+C to cancel; run 'login --code' to type a code instead)")
        System.out.flush()
        return CompletableFuture.completedFuture(true)
    }

    override fun getDeviceCode(previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
        ask(previousCodeWasIncorrect, "Steam Guard code from the Steam app: ")

    override fun getEmailCode(email: String?, previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
        ask(previousCodeWasIncorrect, "Steam Guard code sent to your email${email?.let { " ($it)" } ?: ""}: ")

    private fun ask(previousWrong: Boolean, prompt: String): CompletableFuture<String> {
        if (previousWrong) println("That code was not accepted.")
        if (++attempts > maxAttempts) {
            return CompletableFuture.failedFuture(IllegalStateException("too many wrong Steam Guard codes"))
        }
        val code = console.readLine(prompt)?.trim()
        if (code.isNullOrEmpty()) {
            return CompletableFuture.failedFuture(IllegalStateException("no Steam Guard code entered"))
        }
        return CompletableFuture.completedFuture(code)
    }
}
