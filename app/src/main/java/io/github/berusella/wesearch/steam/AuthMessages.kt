package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.enums.EResult

/** Short explanations for the sign-in results people actually hit. */
object AuthMessages {
    val TRANSIENT: Set<EResult> = setOf(
        EResult.TryAnotherCM, EResult.ServiceUnavailable, EResult.Timeout, EResult.Busy,
        EResult.NoConnection, EResult.RateLimitExceeded, EResult.Pending,
    )

    fun describe(result: EResult?, fallback: String?): String = when (result) {
        EResult.InvalidPassword -> "wrong username or password"
        EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle -> "too many attempts; wait a while and try again"
        EResult.Expired -> "the sign-in request expired; start again"
        EResult.FileNotFound -> "the sign-in request is no longer known to Steam; start again"
        EResult.AccessDenied -> "Steam denied the sign-in"
        EResult.ServiceUnavailable, EResult.TryAnotherCM, EResult.Busy -> "Steam is busy; try again in a minute"
        null -> fallback ?: "unknown error"
        else -> fallback?.takeIf { it.isNotBlank() } ?: result.toString()
    }
}
