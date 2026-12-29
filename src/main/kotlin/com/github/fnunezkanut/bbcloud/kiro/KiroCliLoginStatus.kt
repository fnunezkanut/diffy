package com.github.fnunezkanut.bbcloud.kiro

/** Whether the configured kiro-cli is logged in to Kiro. Only the account type is kept; never email, start URL or region. */
sealed interface KiroCliLoginStatus {
    /** Not checked yet, or kiro-cli is not set up. */
    data object Unknown : KiroCliLoginStatus

    /** A check is running. */
    data object Checking : KiroCliLoginStatus

    /**
     * kiro-cli reports a login; [accountType] is kiro-cli's `accountType` (for example `IamIdentityCenter`, `ApiKey`),
     * null when absent.
     */
    data class LoggedIn(val accountType: String?) : KiroCliLoginStatus

    /** kiro-cli reports no login, or refused a session with "Authentication required". */
    data object NotLoggedIn : KiroCliLoginStatus

    /** The check could not tell (timeout, unexpected output). Specy does not block on it. */
    data object CheckFailed : KiroCliLoginStatus
}