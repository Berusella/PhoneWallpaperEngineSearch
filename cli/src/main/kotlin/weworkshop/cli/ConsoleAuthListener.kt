package weworkshop.cli

import weworkshop.steam.AuthListener
import weworkshop.steam.CredentialsAuthFlow
import weworkshop.steam.GuardKind
import java.io.Console

/**
 * Steam Guard prompts for the terminal. The sign-in keeps polling Steam while the user reads
 * the Steam app, so the prompt runs on its own thread: a line typed at any time is handed to
 * the flow as a code (when Steam accepts codes for this sign-in).
 */
class ConsoleAuthListener(private val console: Console) : AuthListener {
    @Volatile var flow: CredentialsAuthFlow? = null
    @Volatile private var reader: Thread? = null

    override fun waitingForApproval(how: GuardKind, codeAlternative: GuardKind?) {
        println()
        if (how == GuardKind.EMAIL_LINK) {
            println(">>> Open the email from Steam and click the link to allow this sign-in.")
        } else {
            println(">>> Open the Steam app on your phone and APPROVE this sign-in.")
        }
        println(">>> Waiting... (Ctrl+C to cancel)" + if (codeAlternative != null) " Or type a Steam Guard code and press Enter." else "")
        System.out.flush()
        if (codeAlternative != null) startReader()
    }

    override fun codeNeeded(kind: GuardKind, emailHint: String?, previousRejected: Boolean) {
        if (previousRejected) {
            println(
                if (kind == GuardKind.EMAIL_CODE) "That code was not accepted. Use the code from the newest email from Steam."
                else "That code was not accepted. Wait for a new code in the Steam app.",
            )
        }
        println(
            if (kind == GuardKind.EMAIL_CODE) "Type the Steam Guard code sent to your email${emailHint?.let { " ($it)" } ?: ""} and press Enter:"
            else "Type the Steam Guard code from the Steam app and press Enter:",
        )
        System.out.flush()
        startReader()
    }

    override fun checkingCode() = println("checking the code...")

    override fun reconnecting() = println("connection to Steam lost; reconnecting and continuing the same sign-in...")

    override fun log(line: String) = println(line)

    @Synchronized
    private fun startReader() {
        if (reader != null) return
        reader = Thread({
            while (true) {
                val line = console.readLine() ?: return@Thread
                val f = flow ?: return@Thread
                if (line.isBlank()) continue
                if (!f.submitCode(line)) println("(no code is needed right now)")
            }
        }, "code-reader").apply { isDaemon = true; start() }
    }
}
