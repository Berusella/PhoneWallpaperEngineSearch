package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.enums.EResult

/** Results of a token logon that may pass by themselves (Steam busy, network). */
object LogonResults {
    val TRANSIENT: Set<EResult> = setOf(
        EResult.TryAnotherCM, EResult.ServiceUnavailable, EResult.Timeout, EResult.Busy,
        EResult.NoConnection, EResult.RateLimitExceeded, EResult.Pending,
    )
}
