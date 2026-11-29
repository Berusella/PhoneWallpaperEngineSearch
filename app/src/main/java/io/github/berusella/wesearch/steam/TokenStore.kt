package io.github.berusella.wesearch.steam

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the Steam login encrypted on the device.
 *
 * An AES-256-GCM key is generated inside the Android Keystore (it never leaves it); the
 * login is encrypted with it and written to no_backup/, which Android never backs up.
 * androidx.security's EncryptedSharedPreferences would do the same, but its APIs are all
 * deprecated since security-crypto 1.1.0, so this uses the Keystore directly.
 *
 * File layout: 1 byte IV length, IV, ciphertext (with GCM tag) of [LoginCodec.encode].
 */
class TokenStore(
    context: Context,
    fileName: String = "steam-login.bin",
    private val keyAlias: String = "steam_login_v1",
) {
    private val file = File(context.noBackupFilesDir, fileName)

    fun exists(): Boolean = file.isFile

    fun save(login: SavedLogin) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val sealed = cipher.doFinal(LoginCodec.encode(login))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use {
            it.write(iv.size)
            it.write(iv)
            it.write(sealed)
            it.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("could not write ${file.name}")
        }
    }

    /** Null when nothing is saved. Throws if the file exists but cannot be decrypted. */
    fun load(): SavedLogin? {
        if (!file.isFile) return null
        val data = file.readBytes()
        require(data.isNotEmpty()) { "saved login is empty" }
        val ivLen = data[0].toInt() and 0xff
        require(ivLen in 12..16 && data.size > 1 + ivLen) { "saved login is damaged" }
        val ks = keyStore()
        val key = ks.getKey(keyAlias, null) as? SecretKey ?: error("the Keystore key for the saved login is missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 1, ivLen))
        val plain = cipher.doFinal(data, 1 + ivLen, data.size - 1 - ivLen)
        return LoginCodec.decode(plain) ?: error("saved login has an unknown format")
    }

    /** Deletes the file and the key. */
    fun delete() {
        file.delete()
        runCatching { keyStore().deleteEntry(keyAlias) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key(): SecretKey {
        (keyStore().getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
