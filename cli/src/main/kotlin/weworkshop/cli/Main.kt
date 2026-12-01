package weworkshop.cli

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.util.log.LogListener
import `in`.dragonbra.javasteam.util.log.LogManager
import weworkshop.steam.AuthFailure
import weworkshop.steam.AuthListener
import weworkshop.steam.AuthMessages
import weworkshop.steam.GuardKind
import weworkshop.steam.LogOnOutcome
import weworkshop.steam.SteamSession
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.ZstdCheck
import java.io.Console
import java.io.File
import kotlin.system.exitProcess

const val WALLPAPER_ENGINE_APP_ID = 431960

private const val EXIT_OK = 0
private const val EXIT_FAIL = 1
private const val EXIT_USAGE = 2 // bad arguments, or no saved login
private const val EXIT_TOKEN_REJECTED = 3
private const val EXIT_TIMEOUT = 124

private val HELP = """
    we-spike: prototype 1 of a Wallpaper Engine Workshop downloader (JavaSteam).

    Usage: java -Xmx256m -jar we-spike.jar [--timeout SECONDS] COMMAND [ARGS]

    Commands:
      login [--code]            Sign in with username + password (typed, never shown),
                                confirm with Steam Guard, save the refresh token.
                                By default waits for approval in the Steam mobile app;
                                --code asks for a Steam Guard code instead.
      whoami                    Log on with the saved token, print account and license count.
      download PUBFILEID DIR    Download a Wallpaper Engine (app $WALLPAPER_ENGINE_APP_ID) Workshop item
                                into DIR using the saved token. Ends with a RESULT: line.
                                (--anonymous: test the request path without an account;
                                Steam will refuse Wallpaper Engine content.)
      anon                      Log on anonymously (connectivity test, no account needed).
      query [OPTIONS]           Search the Workshop over the Steam connection (no Web API key).
                                Prints the total, the next cursor and record lines.
            --anonymous         no account (otherwise the saved login is used)
            --text T            search text (quotes make a phrase: '"three body"')
            --sort S            popular (default), recent, subscribed, top, updated, relevance
            --days N|all        trend window for popular: 1, 7 (default), 30, 90, 180, 365, all
            --tag Group:Tag     include a tag, repeatable ('Type:Scene', 'Age Rating:Mature')
            --exclude Tag       exclude a tag, repeatable
            --match M           group (default: OR within a group, AND across), all, any
            --cursor C          continue from a next cursor
            --n N               items per page (default 30, max 100; 0 = total only)
            --pages P           follow the cursor for P pages (checks duplicates and the end)
            --delay MS          pause between pages (default 1000)
            --rows R            item rows to print per page (default 10)
            --return LIST       return flags: tags,votes,short,previews,details,children,kv or none
            --language L        QueryFiles language number
            --fields            count which item fields Steam filled
      item [--anonymous] [--description] ID...  Full details for Workshop items
                          (--description also prints each full description).
      names [--anonymous] [--friends] STEAMID... | --from-query N
                                Author names (Player.GetPlayerLinkDetails; --friends uses
                                persona state requests). --from-query N takes the creators of
                                the first N popular items.
      convert DIR OUT [OPTIONS] Convert a downloaded Scene (DIR holds scene.pkg, project.json and
                                the preview; only read) into a .mpkg file OUT for the Wallpaper
                                Engine Android app. No network, no account. Options:
            --reduction N       1 (default, original size), 2 (half) or 4 (quarter)
            --quality Q         auto, original, half or quarter instead of --reduction
            --screen PX         the screen's long edge for --quality auto (default 2280)
            --no-lz4            store converted textures uncompressed
            --no-shader-patch   copy shaders unchanged
            --no-bake           leave scene.json's option values as they are
            --keep-audio        keep sound files (dropped by default)
            --work DIR          scratch folder (default: a temp folder)
      auth-probe [SECONDS]      Test waiting for Steam Guard without an account: start a QR
                                sign-in nobody scans and keep it alive for SECONDS (default
                                150), reconnecting as needed. Exit 0 if it stayed valid.
      --help                    Show this text.

    Saved login: ${'$'}WE_SPIKE_HOME/login.properties, default ~/.local/share/we-spike/
    Exit codes: 0 ok, 1 failed, 2 usage or no saved login, 3 token rejected, 124 timeout.
""".trimIndent()

/** Prints a line and flushes at once, so progress shows up live even when piped. */
@Synchronized
fun out(line: String) {
    println(line)
    System.out.flush()
}

fun err(line: String) {
    System.err.println(line)
    System.err.flush()
}

fun main(args: Array<String>) {
    exitProcess(Cli().run(args.toList()))
}

class Cli {
    @Volatile private var session: SteamSession? = null
    @Volatile private var finished = false
    private var command = ""

    fun run(argv: List<String>): Int {
        val args = argv.toMutableList()
        var timeoutSec: Long? = null
        val t = args.indexOf("--timeout")
        if (t >= 0) {
            timeoutSec = args.getOrNull(t + 1)?.toLongOrNull()?.takeIf { it > 0 }
                ?: return usage("--timeout needs a positive number of seconds")
            args.removeAt(t); args.removeAt(t)
        }
        if (args.isEmpty() || args.any { it == "--help" || it == "-h" }) {
            out(HELP)
            return if (args.isEmpty()) EXIT_USAGE else EXIT_OK
        }
        command = args.removeAt(0)
        // Offline file conversion: no Steam, no native libraries, no watchdog.
        if (command == "convert") return ConvertCli.run(args)

        installLogListener()
        installShutdownHook()
        val probeSeconds = if (command == "auth-probe") args.firstOrNull()?.toLongOrNull() ?: 150L else 0L
        val defaultTimeout = when (command) {
            "login" -> 1200L; "download" -> 3600L; "auth-probe" -> probeSeconds + 120; "query", "item", "names" -> 600L; else -> 90L
        }
        startWatchdog(timeoutSec ?: defaultTimeout)

        return try {
            when (command) {
                "anon" -> if (args.isEmpty()) anon() else usage("anon takes no arguments")
                "whoami" -> if (args.isEmpty()) whoami() else usage("whoami takes no arguments")
                "login" -> login(args)
                "download" -> download(args)
                "query" -> catalog(args) { s, a -> CatalogCli.query(s, CatalogCli.parseQuery(a)) }
                "item" -> catalog(args) { s, a ->
                    val printDescription = a.remove("--description")
                    val ids = a.map { it.toLongOrNull()?.takeIf { v -> v > 0 } ?: throw IllegalArgumentException("'$it' is not a Workshop item id") }
                    if (ids.isEmpty()) throw IllegalArgumentException("item needs at least one id")
                    CatalogCli.item(s, ids, printDescription)
                }
                "names" -> catalog(args) { s, a ->
                    val friends = a.remove("--friends")
                    val from = a.indexOf("--from-query")
                    val ids = if (from >= 0) {
                        val n = a.getOrNull(from + 1)?.toIntOrNull()?.takeIf { it in 1..100 }
                            ?: throw IllegalArgumentException("--from-query needs 1-100")
                        CatalogCli.creatorsFromQuery(s, n)
                    } else {
                        a.map { it.toLongOrNull() ?: throw IllegalArgumentException("'$it' is not a SteamID64") }
                    }
                    if (ids.isEmpty()) throw IllegalArgumentException("names needs SteamID64s or --from-query N")
                    CatalogCli.names(s, ids, friends)
                }
                "auth-probe" -> if (args.size <= 1 && probeSeconds in 1..3600) authProbe(probeSeconds) else usage("auth-probe takes SECONDS (1-3600)")
                else -> usage("unknown command '$command'")
            }
        } catch (e: Exception) {
            val msg = "${e.javaClass.simpleName}: ${e.message}"
            if (command == "download") out("RESULT: FAILED $msg") else err("error: $msg")
            EXIT_FAIL
        } finally {
            session?.close()
            finished = true
        }
    }

    // ---- commands ---------------------------------------------------------------------

    private fun anon(): Int {
        val dataDir = TokenStore.defaultDataDir()
        TokenStore.ensurePrivateDir(dataDir)
        out(NativeLibs.setUpZstd(dataDir))
        out("zstd self-test: ${ZstdCheck.problem() ?: "OK"}")

        val start = System.nanoTime()
        val s = newSession()
        s.connect()
        val r = s.logOnAnonymous()
        val ms = (System.nanoTime() - start) / 1_000_000
        out("anonymous logon: ${r.describe}, steamid ${r.steamId}, ${ms} ms")
        printMemory()
        return if (r.ok) EXIT_OK else EXIT_FAIL
    }

    /**
     * Logs on (anonymously with --anonymous, else with the saved login) and runs [body].
     * Arguments are checked before connecting, so a typo costs no Steam request.
     */
    private fun catalog(argv: MutableList<String>, body: (SteamSession, MutableList<String>) -> Int): Int {
        val anonymous = argv.remove("--anonymous")
        if (command == "query") {
            try {
                CatalogCli.parseQuery(argv)
            } catch (e: IllegalArgumentException) {
                return usage(e.message ?: "bad arguments")
            }
        }
        val store = TokenStore(TokenStore.defaultDataDir())
        val login = if (anonymous) null else (loadLoginOrExplain(store) ?: return EXIT_USAGE)
        val s = newSession()
        val t0 = System.nanoTime()
        s.connect()
        val r = if (login == null) s.logOnAnonymous() else s.logOnWithRefreshToken(login.accountName, login.refreshToken)
        if (!r.ok) {
            out("logon failed: ${r.describe}")
            return if (login == null) EXIT_FAIL else explainRejected(r, store)
        }
        out("logged on (${if (login == null) "anonymous" else "saved login"}) in ${(System.nanoTime() - t0) / 1_000_000} ms")
        return try {
            body(s, argv)
        } catch (e: IllegalArgumentException) {
            usage(e.message ?: "bad arguments")
        }
    }

    private fun authProbe(seconds: Long): Int {
        val s = newSession()
        s.connect()
        val start = System.currentTimeMillis() // wall time, like the flow's deadline (counts deep sleep)
        val flow = s.qrProbeFlow(seconds, object : AuthListener {
            override fun waitingForApproval(how: GuardKind, codeAlternative: GuardKind?) = out("QR session started; waiting ${seconds}s")
            override fun codeNeeded(kind: GuardKind, emailHint: String?, previousRejected: Boolean) = out("unexpected: code asked for")
            override fun checkingCode() {}
            override fun reconnecting() = out("connection lost; reconnecting")
            override fun log(line: String) = out(line)
        })
        val outcome = try {
            flow.run()
            "unexpected: the QR session was confirmed"
        } catch (e: AuthFailure) {
            e.message.orEmpty()
        }
        val secs = (System.currentTimeMillis() - start) / 1000
        return if (outcome == AuthMessages.WAITED_TOO_LONG) {
            out("auth-probe: OK, the same auth session stayed valid for ${secs}s with ${s.reconnectCount} reconnects")
            EXIT_OK
        } else {
            out("auth-probe: FAILED after ${secs}s: $outcome")
            EXIT_FAIL
        }
    }

    private fun whoami(): Int {
        val store = TokenStore(TokenStore.defaultDataDir())
        val login = loadLoginOrExplain(store) ?: return EXIT_USAGE

        val s = newSession()
        s.connect()
        val r = s.logOnWithRefreshToken(login.accountName, login.refreshToken)
        if (!r.ok) return explainRejected(r, store)
        val licenses = s.awaitLicenses()
        out("account: ${login.accountName}")
        out("steamid: ${r.steamId}")
        out("licenses: ${licenses.size}")
        return EXIT_OK
    }

    private fun login(args: List<String>): Int {
        val preferCode = args == listOf("--code")
        if (args.isNotEmpty() && !preferCode) return usage("login only accepts --code")

        val console = interactiveConsole()
            ?: return usage("login needs an interactive terminal (no console found); run it directly in Termux")

        val username = console.readLine("Steam username: ")?.trim().orEmpty()
        if (username.isEmpty()) return usage("no username entered")
        val password = console.readPassword("Steam password (not shown): ") ?: CharArray(0)
        if (password.isEmpty()) return usage("no password entered")

        val store = TokenStore(TokenStore.defaultDataDir())
        val s = newSession()
        val result = try {
            s.connect()
            out("signing in...")
            val listener = ConsoleAuthListener(console)
            val flow = s.credentialsFlow(
                username = username,
                password = password,
                deviceName = "WE Workshop prototype (Termux)",
                preferCode = preferCode,
                listener = listener,
            )
            listener.flow = flow
            flow.run()
        } catch (e: AuthFailure) {
            err("login failed: ${e.message}" + (e.result?.let { " ($it)" } ?: ""))
            return EXIT_FAIL
        } finally {
            password.fill('\u0000')
        }

        store.save(SavedLogin(result.accountName, result.refreshToken))
        // Prove the saved token works the way whoami/download will use it.
        val r = s.logOnWithRefreshToken(result.accountName, result.refreshToken)
        if (!r.ok) {
            err("token saved to ${store.file}, but logging on with it failed: ${r.describe}")
            return EXIT_FAIL
        }
        out("logged in as ${result.accountName}, token saved")
        return EXIT_OK
    }

    private fun download(args: MutableList<String>): Int {
        val anonymous = args.remove("--anonymous")
        if (args.size != 2) return usage("download needs PUBFILEID and DIR")
        val pubFileId = args[0].toLongOrNull()?.takeIf { it > 0 } ?: return usage("'${args[0]}' is not a Workshop item id")
        val outputDir = File(args[1]).absoluteFile

        val store = TokenStore(TokenStore.defaultDataDir())
        // Check for a saved login before touching the network.
        val login = if (anonymous) null else (loadLoginOrExplain(store) ?: return EXIT_USAGE)

        TokenStore.ensurePrivateDir(store.dataDir)
        out(NativeLibs.setUpZstd(store.dataDir))
        ZstdCheck.problem()?.let {
            out("RESULT: FAILED $it")
            return EXIT_FAIL
        }

        val s = newSession()
        s.connect()
        val r = if (login == null) s.logOnAnonymous() else s.logOnWithRefreshToken(login.accountName, login.refreshToken)
        if (!r.ok) {
            val code = if (login == null) EXIT_FAIL else explainRejected(r, store)
            out("RESULT: FAILED logon ${r.describe}")
            return code
        }
        val licenses = if (login == null) emptyList() else s.awaitLicenses()
        out("logged on (${login?.accountName ?: "anonymous"}, ${licenses.size} licenses); item $pubFileId -> $outputDir")

        val res = WorkshopDownloader(s, ::out).download(WALLPAPER_ENGINE_APP_ID, pubFileId, outputDir, licenses)
        printMemory()
        return when (res) {
            is WorkshopDownloader.Result.Done -> {
                out("RESULT: OK ${res.bytes} bytes, ${res.files} files")
                EXIT_OK
            }
            is WorkshopDownloader.Result.Failure -> {
                out("RESULT: FAILED ${res.detail}")
                EXIT_FAIL
            }
        }
    }

    // ---- helpers ----------------------------------------------------------------------

    private fun newSession(): SteamSession = SteamSession { out(it) }.also { session = it }

    private fun loadLoginOrExplain(store: TokenStore): SavedLogin? {
        if (!store.exists()) {
            err("no saved login at ${store.file}; run 'login' first")
            if (command == "download") out("RESULT: FAILED no saved login")
            return null
        }
        return store.load() ?: run {
            err("saved login at ${store.file} is unreadable; run 'login' again")
            if (command == "download") out("RESULT: FAILED unreadable saved login")
            null
        }
    }

    private fun explainRejected(r: LogOnOutcome, store: TokenStore): Int {
        val transient = setOf(
            EResult.TryAnotherCM, EResult.ServiceUnavailable, EResult.Timeout, EResult.Busy,
            EResult.NoConnection, EResult.RateLimitExceeded,
        )
        return if (r.result in transient) {
            err("Steam logon failed temporarily (${r.describe}); try again in a minute")
            EXIT_FAIL
        } else {
            err("Steam rejected the saved token (${r.describe}). ${store.file} was kept; run 'login' to replace it.")
            EXIT_TOKEN_REJECTED
        }
    }

    private fun usage(msg: String): Int {
        err("error: $msg (see --help)")
        return EXIT_USAGE
    }

    private fun printMemory() {
        val rt = Runtime.getRuntime()
        out("jvm heap: ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB used of ${rt.maxMemory() / 1048576} MB max")
    }

    /** System.console() can be non-null without a terminal on JDK 22+; check isTerminal there. */
    private fun interactiveConsole(): Console? {
        val c = System.console() ?: return null
        return try {
            if (Console::class.java.getMethod("isTerminal").invoke(c) as Boolean) c else null
        } catch (_: NoSuchMethodException) {
            c
        }
    }

    /**
     * JavaSteam only logs through listeners we register. We print error lines (class name and
     * message, no stack traces) and drop debug lines entirely, so nothing verbose can reach
     * the terminal. JavaSteam's error messages do not contain passwords or tokens.
     */
    private fun installLogListener() {
        LogManager.addListener(object : LogListener {
            override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) {}
            override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) {
                val detail = throwable?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""
                err("[${clazz.simpleName}] ${message?.trim() ?: ""}$detail")
            }
        })
    }

    /** Ctrl+C / SIGTERM: say so, then disconnect from Steam (bounded to a few seconds). */
    private fun installShutdownHook() {
        Runtime.getRuntime().addShutdownHook(Thread {
            if (!finished) {
                if (command == "download") out("RESULT: FAILED interrupted") else err("interrupted")
                session?.close()
            }
        })
    }

    /** Hard upper bound on the run time, so nothing can hang forever. */
    private fun startWatchdog(seconds: Long) {
        Thread({
            try {
                Thread.sleep(seconds * 1000)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (command == "download") out("RESULT: FAILED timed out after ${seconds}s") else err("error: timed out after ${seconds}s")
            finished = true // the shutdown hook should not print "interrupted" as well
            Thread({ Thread.sleep(8000); Runtime.getRuntime().halt(EXIT_TIMEOUT) }).apply { isDaemon = true }.start()
            session?.close()
            exitProcess(EXIT_TIMEOUT)
        }, "watchdog").apply { isDaemon = true }.start()
    }
}
