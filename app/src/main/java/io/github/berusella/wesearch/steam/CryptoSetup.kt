package io.github.berusella.wesearch.steam

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

/**
 * JavaSteam's CryptoHelper looks up its ciphers through a provider named "BC". On Android
 * that name belongs to a stripped-down platform copy of BouncyCastle (most algorithms
 * removed since Android 9), and CryptoHelper's own attempt to insert the real one silently
 * does nothing because the name is taken. So, before any JavaSteam class loads, replace the
 * platform "BC" with the full BouncyCastle. It goes at the end of the provider list, so
 * calls that don't name a provider keep using Android's Conscrypt as before.
 */
object CryptoSetup {
    fun install(): String {
        val before = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        if (before is BouncyCastleProvider) return "crypto: full BouncyCastle already registered"
        Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        val position = Security.addProvider(BouncyCastleProvider())
        val replaced = before?.let { "replaced platform ${it.javaClass.name}" } ?: "no platform BC present"
        return "crypto: registered BouncyCastle (${BouncyCastleProvider().info}) as BC at position $position; $replaced"
    }
}
