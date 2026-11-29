package weworkshop.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamCoreTest {
    @Test
    fun cryptoCheckPassesWithBouncyCastle() {
        assertNull(CryptoCheck.problem())
        assertTrue(CryptoCheck.describeProvider(), CryptoCheck.describeProvider().startsWith("BC = org.bouncycastle"))
    }

    @Test
    fun workshopFileTypeWorkaroundStillApplies() {
        // Fails loudly if a JavaSteam update renames the private field the workaround patches.
        assertTrue(WorkshopDownloader.allowWorkshopFileTypeZero())
    }

    @Test
    fun logOnOutcomeDescribe() {
        val o = LogOnOutcome(`in`.dragonbra.javasteam.enums.EResult.OK, `in`.dragonbra.javasteam.enums.EResult.Invalid, null)
        assertEquals("OK", o.describe)
    }
}
