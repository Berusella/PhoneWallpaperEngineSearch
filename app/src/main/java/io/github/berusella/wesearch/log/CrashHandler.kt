package io.github.berusella.wesearch.log

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes an uncaught exception (redacted, with the last log lines) to app storage, then lets
 * Android's default handler end the process. The next launch shows it in the log.
 */
object CrashHandler {
    private const val FILE = "last-crash.txt"

    fun install(context: Context) {
        val file = File(context.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val text = buildString {
                    appendLine("Crash at $stamp in thread '${thread.name}':")
                    appendLine(AppLog.redactor.redact(AppLog.traceOf(error, maxLines = 80)))
                    appendLine("Last log lines before the crash:")
                    AppLog.lines.value.takeLast(30).forEach { appendLine(it) }
                }
                file.writeText(text)
            } catch (_: Throwable) {
                // nothing more we can do
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Returns the crash report from the previous run, once, and deletes it. */
    fun takePending(context: Context): String? {
        val file = File(context.filesDir, FILE)
        if (!file.isFile) return null
        return try {
            file.readText().trimEnd()
        } catch (e: Exception) {
            "(crash report unreadable: $e)"
        } finally {
            file.delete()
        }
    }
}
