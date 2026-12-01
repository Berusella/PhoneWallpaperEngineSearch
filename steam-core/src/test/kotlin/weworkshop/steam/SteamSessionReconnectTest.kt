package weworkshop.steam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** reconnect() must not start a new connect once the sign-in was cancelled or the session closed (review A-9). No network. */
class SteamSessionReconnectTest {
    @Test
    fun aClosedSessionDoesNotConnectAgain() {
        val log = mutableListOf<String>()
        val s = SteamSession(null) { synchronized(log) { log += it } }
        s.close()
        try {
            s.reconnect(1)
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertFalse(synchronized(log) { log.any { it.startsWith("connecting to Steam") } })
    }

    @Test
    fun aCancelledThreadDoesNotConnectAgain() {
        val log = mutableListOf<String>()
        val s = SteamSession(null) { synchronized(log) { log += it } }
        try {
            Thread.currentThread().interrupt()
            try {
                s.reconnect(1)
                fail("expected InterruptedException")
            } catch (_: InterruptedException) {
            }
            assertFalse(synchronized(log) { log.any { it.startsWith("connecting to Steam") } })
            assertTrue(synchronized(log) { log.any { it.startsWith("reconnecting") } })
        } finally {
            Thread.interrupted()
            s.close()
        }
    }
}
