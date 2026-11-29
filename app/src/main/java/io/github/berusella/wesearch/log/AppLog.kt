package io.github.berusella.wesearch.log

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The on-screen log: the only diagnostics channel, since the phone has no adb. Every line
 * passes through [redactor] before it is kept, shown, copied or sent to logcat.
 */
object AppLog {
    private const val TAG = "WeSearch"
    private const val MAX_LINES = 3000
    private const val MAX_TRACE_LINES = 40

    val redactor = Redactor()
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun i(message: String) = add(message)

    fun e(message: String, t: Throwable? = null) =
        add("ERROR " + message + (t?.let { "\n" + traceOf(it) } ?: ""))

    /** Stack trace of [t], cause chain included, cut to a readable length. */
    fun traceOf(t: Throwable, maxLines: Int = MAX_TRACE_LINES): String {
        val all = t.stackTraceToString().trimEnd().lines()
        val kept = all.take(maxLines)
        return (kept + if (all.size > maxLines) listOf("\t... ${all.size - maxLines} more lines") else emptyList())
            .joinToString("\n")
    }

    @Synchronized
    private fun add(raw: String) {
        val clean = redactor.redact(raw)
        val stamp = time.format(Date())
        val newLines = clean.lines().mapIndexed { i, l -> if (i == 0) "$stamp $l" else "             $l" }
        newLines.forEach { Log.i(TAG, it) }
        val current = _lines.value
        _lines.value = if (current.size + newLines.size > MAX_LINES) {
            (current + newLines).takeLast(MAX_LINES)
        } else {
            current + newLines
        }
    }

    @Synchronized
    fun clear() {
        _lines.value = emptyList()
    }

    fun text(): String = _lines.value.joinToString("\n")
}
