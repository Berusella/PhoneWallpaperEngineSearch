package io.github.berusella.wesearch.log

import java.util.concurrent.ConcurrentHashMap

/**
 * Removes secrets from log text before it is stored or shown.
 *
 * Two layers: values registered at runtime (account name, refresh and access tokens) are
 * replaced wherever they appear, ignoring case; and anything shaped like a JWT (Steam's
 * tokens are JWTs) is replaced even if nobody registered it. Passwords and Steam Guard codes
 * are never logged in the first place, so they are not registered here either.
 */
class Redactor {
    private val secrets = ConcurrentHashMap<String, String>() // value -> label

    fun addSecret(value: String?, label: String) {
        val v = value?.trim() ?: return
        if (v.length >= MIN_LENGTH) secrets[v] = label
    }

    fun redact(text: String): String {
        var out = text
        // Longest first, so a token that contains the account name is replaced as a whole.
        for ((value, label) in secrets.entries.sortedByDescending { it.key.length }) {
            out = out.replace(value, "<$label>", ignoreCase = true)
        }
        return JWT.replace(out, "<token>")
    }

    companion object {
        const val MIN_LENGTH = 3
        /** header.payload.signature, base64url; Steam's start with "eyA" or "eyJ". */
        val JWT = Regex("""ey[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}""")
    }
}
