package io.github.berusella.wesearch.steam

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** The saved login: account name and Steam's long-lived refresh token. */
class SavedLogin(val accountName: String, val refreshToken: String) {
    override fun toString() = "SavedLogin(<account>, <token>)" // never leak either into a log
    override fun equals(other: Any?) = other is SavedLogin && other.accountName == accountName && other.refreshToken == refreshToken
    override fun hashCode() = accountName.hashCode() * 31 + refreshToken.hashCode()
}

/** Plaintext layout inside the encrypted blob: version, then two UTF strings. */
object LoginCodec {
    private const val VERSION = 1

    fun encode(login: SavedLogin): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeInt(VERSION)
            it.writeUTF(login.accountName)
            it.writeUTF(login.refreshToken)
        }
        return bytes.toByteArray()
    }

    /** Returns null for anything that is not a complete version-1 record. */
    fun decode(data: ByteArray): SavedLogin? = try {
        DataInputStream(ByteArrayInputStream(data)).use {
            if (it.readInt() != VERSION) return null
            val name = it.readUTF()
            val token = it.readUTF()
            if (it.read() != -1 || name.isBlank() || token.isBlank()) null else SavedLogin(name, token)
        }
    } catch (_: java.io.IOException) {
        null
    }
}
