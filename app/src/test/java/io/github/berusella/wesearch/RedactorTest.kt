package io.github.berusella.wesearch

import io.github.berusella.wesearch.log.Redactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactorTest {
    // Shaped like Steam's JWTs, but made up.
    private val fakeJwt = "eyAidHlwIjogIkpXVCIsICJhbGciOiAiRWREU0EiIH0.eyAiaXNzIjogInN0ZWFtIiB9.c2lnbmF0dXJlLXBhcnQtbm90LXJlYWw"

    @Test
    fun registeredSecretsAreReplacedIgnoringCase() {
        val r = Redactor()
        r.addSecret("SomeUser", "account")
        assertEquals("logged in as <account> (<account>)", r.redact("logged in as SomeUser (someuser)"))
    }

    @Test
    fun theAccountNameIsReplacedOnlyAsAWholeWord() {
        val r = Redactor()
        r.addSecret("team", "account")
        assertEquals(
            "Steam: logged in as <account>; teams, team_x and team2 stay; (<account>) and /<account>/ go",
            r.redact("Steam: logged in as team; teams, team_x and team2 stay; (TEAM) and /team/ go"),
        )
    }

    @Test
    fun clearForgetsRegisteredValues() {
        val r = Redactor()
        r.addSecret("SomeUser", "account")
        r.addSecret("xxabcxx-token-value", "token")
        r.clear()
        assertEquals("SomeUser xxabcxx-token-value", r.redact("SomeUser xxabcxx-token-value"))
        // The JWT layer stays.
        assertEquals("<token>", r.redact(fakeJwt))
    }

    @Test
    fun jwtShapedTextIsReplacedEvenIfNotRegistered() {
        val r = Redactor()
        val out = r.redact("token=$fakeJwt end")
        assertEquals("token=<token> end", out)
    }

    @Test
    fun registeredTokenWinsOverAccountInsideIt() {
        val r = Redactor()
        r.addSecret("abc", "account")
        r.addSecret("xxabcxx-token-value", "token")
        assertEquals("<token>", r.redact("xxabcxx-token-value"))
    }

    @Test
    fun shortValuesAreNotRegistered() {
        val r = Redactor()
        r.addSecret("ab", "account")
        assertEquals("ab cd", r.redact("ab cd"))
    }

    @Test
    fun ordinaryNumbersAndHashesSurvive() {
        val r = Redactor()
        val line = "depot 431960 manifest 3152308606381350624 sha 9f86d081884c7d659a2feaa0c55ad015a3bf4f1b"
        assertEquals(line, r.redact(line))
        assertFalse(r.redact("a.b.c").contains("<token>"))
    }
}
