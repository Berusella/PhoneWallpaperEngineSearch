package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Review D-L4: description links that leave Steam ask first, look-alike addresses are refused. */
class LinkSafetyTest {
    @Test
    fun steamLinksWithAPlainLabelOpenAtOnce() {
        val u = "https://steamcommunity.com/sharedfiles/filedetails/?id=1"
        assertEquals(LinkDecision.Open, LinkSafety.decide(u, "my other wallpaper"))
        assertEquals(LinkDecision.Open, LinkSafety.decide(u, u))
        assertEquals(LinkDecision.Open, LinkSafety.decide("https://store.steampowered.com/app/431960", "Wallpaper Engine"))
        assertEquals(LinkDecision.Open, LinkSafety.decide("https://store.steampowered.com/app/431960", "store.steampowered.com/app/431960"))
    }

    @Test
    fun otherHostsAskWithTheRealHost() {
        assertEquals(LinkDecision.Confirm("evil.example"), LinkSafety.decide("https://evil.example/login", "click"))
        assertEquals(LinkDecision.Confirm("www.youtube.com"), LinkSafety.decide("https://www.youtube.com/watch?v=x", "Video"))
        // Look-alike of a Steam host is not a subdomain of it.
        assertEquals(LinkDecision.Confirm("steamcommunity.com.evil.example"), LinkSafety.decide("https://steamcommunity.com.evil.example/", "x"))
        assertEquals(LinkDecision.Confirm("notsteampowered.com"), LinkSafety.decide("https://notsteampowered.com/", "x"))
    }

    @Test
    fun aLabelShowingAnotherAddressAsksEvenForAnOtherwiseTrustedLink() {
        assertEquals(
            LinkDecision.Confirm("evil.example"),
            LinkSafety.decide("https://evil.example/login", "https://steamcommunity.com/sharedfiles/filedetails/?id=1"),
        )
        assertEquals(
            LinkDecision.Confirm("steamcommunity.com"),
            LinkSafety.decide("https://steamcommunity.com/linkfilter/", "www.other.example/page"),
        )
        // Labels that only look a bit like addresses don't count.
        assertEquals(LinkDecision.Open, LinkSafety.decide("https://steamcommunity.com/x", "v1.2"))
        assertEquals(LinkDecision.Open, LinkSafety.decide("https://steamcommunity.com/x", "image.png"))
    }

    @Test
    fun userinfoAndNonAsciiHostsAreRefused() {
        for (bad in listOf(
            "https://steamcommunity.com@evil.example/",
            "https://user:pw@evil.example/",
            "https://stеamcommunity.com/", // Cyrillic e
            "https://steamcommunity.com‮/moc.live",
            "https://example.com/‮path",
            "https://example.com/a b",
            "https://example.com:99999999/",
            "https://localhost/",
        )) {
            assertNull("accepted: $bad", BbCode.safeUrl(bad))
            assertEquals("decided: $bad", LinkDecision.Refuse, LinkSafety.decide(bad, "x"))
        }
        // As a [url=...] tag they are plain text, not links.
        assertEquals(emptyList<String>(), BbCode.links(BbCode.parse("[url=https://steamcommunity.com@evil.example/]Steam[/url]")))
    }

    @Test
    fun portsAndPlainHostsStillWork() {
        assertEquals("example.com", LinkSafety.host("https://example.com:8080/x"))
        assertEquals("example.com", LinkSafety.host("HTTP://EXAMPLE.COM"))
        assertNull(LinkSafety.host("ftp://example.com/"))
    }
}
