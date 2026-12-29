package com.github.fnunezkanut.bbcloud.kiro

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Reads the output of `kiro-cli whoami --format json` (verified on 3.13.0). Logged in: exit 0 and a first stdout line
 * such as `{"accountType":"IamIdentityCenter",...}`, followed by plain text. Not logged in: exit 1 and
 * `{"account":null}` on stderr. Only the account type is kept.
 */
internal object KiroCliWhoamiParser {
    fun parse(exitCode: Int, stdout: String, stderr: String): KiroCliLoginStatus {
        val json = firstJsonObject(text = stdout) ?: firstJsonObject(text = stderr)
        val accountType = (json?.get("accountType") as? JsonPrimitive)?.takeUnless { value -> value is JsonNull }?.contentOrNull
        if (exitCode == 0 && accountType != null) {
            return KiroCliLoginStatus.LoggedIn(accountType = accountType)
        }
        val reportsNoAccount = json != null && json.containsKey("account") && json["account"] is JsonNull
        val saysNotLoggedIn = exitCode != 0 && "$stdout\n$stderr".contains(NOT_LOGGED_IN, ignoreCase = true)
        if (reportsNoAccount || saysNotLoggedIn) {
            return KiroCliLoginStatus.NotLoggedIn
        }
        return KiroCliLoginStatus.CheckFailed
    }

    private fun firstJsonObject(text: String): JsonObject? {
        val line = text.lineSequence().map { candidate -> candidate.trim() }.firstOrNull { candidate -> candidate.startsWith("{") } ?: return null
        return try {
            Json.parseToJsonElement(line) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private const val NOT_LOGGED_IN = "Not logged in"
}