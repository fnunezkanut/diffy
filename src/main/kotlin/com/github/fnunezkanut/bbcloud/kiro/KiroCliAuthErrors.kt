package com.github.fnunezkanut.bbcloud.kiro

/** Kiro's page on logging in kiro-cli, linked from Specy and Settings when kiro-cli is not logged in. */
internal const val KIRO_LOGIN_DOCS_URL = "https://kiro.dev/docs/cli/authentication/"

/** The command that logs kiro-cli in to Kiro; Diffy only offers to copy it, since it is interactive. */
internal const val KIRO_LOGIN_COMMAND = "kiro-cli login"

private const val AUTH_REQUIRED_CODE = -32000
private const val AUTH_REQUIRED = "Authentication required"
private const val NOT_LOGGED_IN = "Not logged in"

/**
 * Whether a JSON-RPC error from `kiro-cli acp` means it is not logged in to Kiro. kiro-cli 3.13.0 answers `session/new`
 * with code -32000 and the message "Authentication required. Not logged in. Set the KIRO_API_KEY environment variable
 * or run `kiro-cli login` first. Then reconnect to start the Kiro agent." Any code counts when the message says
 * "Authentication required", in case a later kiro-cli changes the code.
 */
internal fun isKiroAuthRequired(code: Int?, message: String?): Boolean {
    if (message == null) {
        return false
    }
    if (message.contains(AUTH_REQUIRED, ignoreCase = true)) {
        return true
    }
    return code == AUTH_REQUIRED_CODE && message.contains(NOT_LOGGED_IN, ignoreCase = true)
}