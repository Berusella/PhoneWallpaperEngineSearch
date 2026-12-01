package io.github.berusella.wesearch.log

import java.util.concurrent.ConcurrentHashMap

/**
 * Removes secrets from log text before it is stored or shown.
 *
 * Two layers: values registered at runtime (account name, refresh and access tokens) are
 * replaced wherever they appear, ignoring case; and anything shaped like a JWT (Steam's
 * tokens are JWTs) is replaced even if nobody registered it. Passwords and Steam Guard codes
 * are never logged in the first place, so they are not registered here either.
 *
 * The account name is replaced only as a whole word (Steam account names are letters, digits
 * and underscores), so a name such as "team" doesn't turn "Steam" into "S<account>", which
 * would both garble the log and give the name away. Tokens are replaced wherever they appear.
 */
class Redactor {
    private class Secret(val label: String, val pattern: Regex?)

    private val secrets = ConcurrentHashMap<String, Secret>() // value -> label and, for whole-word labels, its pattern

    fun addSecret(value: String?, label: String) {
        val v = value?.trim() ?: return
        if (v.length < MIN_LENGTH) return
        val pattern = if (label in WHOLE_WORD_LABELS) {
            Regex("(?<![A-Za-z0-9_])" + Regex.escape(v) + "(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)
        } else {
            null
        }
        secrets[v] = Secret(label, pattern)
    }

    /** Forgets every registered value (sign-out); text logged before stays redacted. */
    fun clear() {
        secrets.clear()
    }

    fun redact(text: String): String {
        var out = text
        // Longest first, so a token that contains the account name is replaced as a whole.
        for ((value, s) in secrets.entries.sortedByDescending { it.key.length }) {
            out = s.pattern?.replace(out, Regex.escapeReplacement("<${s.label}>"))
                ?: out.replace(value, "<${s.label}>", ignoreCase = true)
        }
        return JWT.replace(out, "<token>")
    }

    companion object {
        const val MIN_LENGTH = 3
        private val WHOLE_WORD_LABELS = setOf("account")

        /** header.payload.signature, base64url; Steam's start with "eyA" or "eyJ". */
        val JWT = Regex("""ey[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}""")
    }
}
