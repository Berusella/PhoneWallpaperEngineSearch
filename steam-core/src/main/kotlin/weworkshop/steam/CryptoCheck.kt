package weworkshop.steam

import `in`.dragonbra.javasteam.util.crypto.CryptoHelper
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Security
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * JavaSteam asks for its ciphers by provider name (CryptoHelper.SEC_PROV, normally "BC").
 * On Android the platform already has a cut-down provider called "BC" that lacks most of
 * them, so the app swaps in the full BouncyCastle before JavaSteam loads. This check runs
 * every algorithm the sign-in and the depot download use, so a wrong provider shows up as a
 * clear message instead of a failure halfway through a login or download.
 */
object CryptoCheck {
    /** e.g. "BC = org.bouncycastle.jce.provider.BouncyCastleProvider (BouncyCastle Security Provider v1.83)". */
    fun describeProvider(): String {
        val name = CryptoHelper.SEC_PROV
        val p = Security.getProvider(name)
        // Provider.info, not versionStr: versionStr is Java 9+ and missing on older Android.
        return "$name = ${p?.javaClass?.name ?: "missing"}" + (p?.info?.let { " ($it)" } ?: "")
    }

    /** Returns null if everything works, otherwise what failed. */
    fun problem(): String? {
        var step = "load CryptoHelper"
        return try {
            val prov = CryptoHelper.SEC_PROV

            step = "SHA-1"
            MessageDigest.getInstance("SHA-1", prov).digest(ByteArray(8))

            step = "AES (CryptoHelper.symmetricEncrypt/Decrypt)"
            val key = ByteArray(32) { it.toByte() }
            val data = ByteArray(100) { (it * 3).toByte() }
            val back = CryptoHelper.symmetricDecrypt(CryptoHelper.symmetricEncrypt(data, key), key)
            if (!back.contentEquals(data)) return "AES round trip returned wrong data"

            step = "AES/ECB/NoPadding"
            Cipher.getInstance("AES/ECB/NoPadding", prov).init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))

            step = "RSA key generation"
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
            for (transform in listOf("RSA/None/PKCS1Padding", "RSA/None/OAEPWithSHA1AndMGF1Padding")) {
                step = transform
                val enc = Cipher.getInstance(transform, prov).apply { init(Cipher.ENCRYPT_MODE, pair.public) }.doFinal(data.copyOf(32))
                val dec = Cipher.getInstance(transform, prov).apply { init(Cipher.DECRYPT_MODE, pair.private) }.doFinal(enc)
                if (!dec.contentEquals(data.copyOf(32))) return "$transform round trip returned wrong data"
            }
            null
        } catch (t: Throwable) {
            "crypto check failed at $step: ${t.javaClass.simpleName}: ${t.message}"
        }
    }
}
