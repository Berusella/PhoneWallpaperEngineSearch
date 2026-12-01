package io.github.berusella.wesearch

import android.util.Log
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Runs a test a second time when, and only when, it failed with Compose's
 * "performMeasureAndLayout called during measure layout" from inside Espresso's onIdle. Seen
 * twice in about a hundred CI runs, in two different live-data tests (Browse and the GIF
 * preview), never twice in a row and never in the app's own code paths: a re-entrant layout
 * pass while Espresso drains the main looper during a recomposition from network results.
 * Any other failure, or this one twice, still fails the test. The retry is logged.
 *
 * Put it outside the compose rule (RuleChain) so the activity starts fresh for the retry.
 */
class MeasureRaceRetry : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            try {
                base.evaluate()
            } catch (t: Throwable) {
                if (!isMeasureRace(t)) throw t
                Log.i("WeSmoke", "flaky: ${description.methodName} hit the Compose measure race in Espresso.onIdle; running it once more")
                base.evaluate()
            }
        }
    }

    companion object {
        const val MESSAGE = "performMeasureAndLayout called during measure layout"

        fun isMeasureRace(t: Throwable): Boolean {
            var c: Throwable? = t
            var depth = 0
            while (c != null && depth++ < 10) {
                if (c.message?.contains(MESSAGE) == true) return true
                c = c.cause
            }
            return false
        }
    }
}
