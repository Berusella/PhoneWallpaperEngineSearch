package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.enums.EResult

/**
 * How a failed token logon is read (review A-4). Only [REJECTED] deletes the saved login;
 * [TRANSIENT] waits and retries without limit (Steam busy, network). Every other result is
 * unknown: the login is kept, but after [UNKNOWN_LIMIT] unknown failures in a row (no logon
 * with it succeeding in between) the app stops using it until the user signs in again or
 * taps Retry, and says the sign-in needs attention, so a rejection Steam reports with a code
 * not listed here can't keep the queue retrying for ever.
 */
object LogonResults {
    /** Steam said the saved login itself is no good. */
    val REJECTED: Set<EResult> = setOf(
        EResult.InvalidPassword, EResult.AccessDenied, EResult.Expired, EResult.Revoked,
        EResult.InvalidSignature, EResult.AccountLogonDenied, EResult.AccountLogonDeniedNoMail,
        EResult.AccountLogonDeniedVerifiedEmailRequired, EResult.AccountLoginDeniedNeedTwoFactor,
        EResult.InvalidLoginAuthCode, EResult.ExpiredLoginAuthCode, EResult.RequirePasswordReEntry,
        EResult.CachedCredentialInvalid, EResult.AccountNotFound, EResult.AccountDisabled,
        EResult.AccountDeleted, EResult.AccountLockedDown, EResult.InvalidName,
    )

    /** Results that pass by themselves; never counted. */
    val TRANSIENT: Set<EResult> = setOf(
        EResult.TryAnotherCM, EResult.ServiceUnavailable, EResult.Timeout, EResult.Busy,
        EResult.NoConnection, EResult.RateLimitExceeded, EResult.Pending,
        EResult.AccountLoginDeniedThrottle, EResult.TryLater,
    )

    /** Unknown failures in a row (logon results or passing errors reading the file) before the login is set aside. */
    const val UNKNOWN_LIMIT = 5
}
