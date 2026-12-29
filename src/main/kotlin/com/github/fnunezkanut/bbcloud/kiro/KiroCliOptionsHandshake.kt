package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.kiro.acp.isV3Engine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The ACP exchange that reads the session options of `kiro-cli acp`, one JSON-RPC message per line: `initialize` (which
 * must come from the v3 engine, else [needsUpdate]), then `session/new` in [cwd], then `session/delete`, so the probe
 * leaves no session behind. kiro-cli 3.13 sometimes leaves the `model` option out of the `session/new` result and sends
 * it in a `session/update` `config_option_update` notification, before or after the result; those notifications are
 * read, every other notification is ignored and requests from the agent are refused. While [isAwaitingOptions], the
 * caller calls [onOptionsTimeout] after waiting long enough, and the options fall back to the single model `auto`.
 * When `session/new` fails because kiro-cli is not logged in to Kiro, [notLoggedIn] is set. It does no I/O, so it can be unit tested.
 */
internal class KiroCliOptionsHandshake(private val cwd: String, private val clientVersion: String) {
    /** The lines to write to `kiro-cli` after one incoming line, and whether the exchange is over. */
    data class Reply(val outgoing: List<String>, val finished: Boolean)

    /** The options from the session; null until then, and when it failed. */
    var options: KiroCliSessionOptions? = null
        private set

    /** True when kiro-cli answered but does not run the v3 engine. */
    var needsUpdate: Boolean = false
        private set

    /** True when `session/new` failed because kiro-cli is not logged in to Kiro ("Authentication required"). */
    var notLoggedIn: Boolean = false
        private set

    /** True after a `session/new` result without models, until the models arrive or [onOptionsTimeout] is called. */
    var isAwaitingOptions: Boolean = false
        private set

    /** True when [options] are the `auto` fallback of [onOptionsTimeout]. */
    var usedFallback: Boolean = false
        private set

    private var sessionId: String? = null
    private var sessionResult: JsonObject? = null
    private var notifiedOptions: KiroCliSessionOptions? = null

    /** The first line to write. */
    fun start(): String {
        return request(
            id = INITIALIZE_ID,
            method = "initialize",
            params = buildJsonObject {
                put(key = "protocolVersion", value = PROTOCOL_VERSION)
                putJsonObject(key = "clientCapabilities") {}
                putJsonObject(key = "clientInfo") {
                    put(key = "name", value = CLIENT_NAME)
                    put(key = "version", value = clientVersion)
                }
            }
        )
    }

    /** Handles one line that `kiro-cli` wrote. */
    fun onLine(line: String): Reply {
        val message = parseObject(line = line) ?: return Reply(outgoing = emptyList(), finished = false)
        val id = message["id"]
        val method = message["method"]
        if (method != null) {
            if (id == null) {
                return onNotification(method = (method as? JsonPrimitive)?.contentOrNull, params = message["params"] as? JsonObject)
            }
            val refusal = buildJsonObject {
                put(key = "jsonrpc", value = "2.0")
                put(key = "id", element = id)
                putJsonObject(key = "error") {
                    put(key = "code", value = METHOD_NOT_FOUND)
                    put(key = "message", value = "Method not found")
                }
            }
            return Reply(outgoing = listOf(refusal.toString()), finished = false)
        }
        val result = message["result"] as? JsonObject
        val messageId = (id as? JsonPrimitive)?.contentOrNull
        if (messageId == NEW_SESSION_ID.toString()) {
            val error = message["error"] as? JsonObject
            if (error != null) {
                val code = (error["code"] as? JsonPrimitive)?.intOrNull
                val errorMessage = (error["message"] as? JsonPrimitive)?.contentOrNull
                notLoggedIn = isKiroAuthRequired(code = code, message = errorMessage)
            }
        }
        return when (messageId) {
            INITIALIZE_ID.toString() -> onInitialized(result = result)
            NEW_SESSION_ID.toString() -> onSessionCreated(result = result)
            DELETE_SESSION_ID.toString() -> Reply(outgoing = emptyList(), finished = true)
            else -> Reply(outgoing = emptyList(), finished = false)
        }
    }

    private fun onInitialized(result: JsonObject?): Reply {
        if (result == null) {
            return Reply(outgoing = emptyList(), finished = true)
        }
        if (!isV3Engine(initializeResult = result)) {
            needsUpdate = true
            return Reply(outgoing = emptyList(), finished = true)
        }
        val newSession = request(
            id = NEW_SESSION_ID,
            method = "session/new",
            params = buildJsonObject {
                put(key = "cwd", value = cwd)
                putJsonArray(key = "mcpServers") {}
            }
        )
        return Reply(outgoing = listOf(newSession), finished = false)
    }

    private fun onSessionCreated(result: JsonObject?): Reply {
        if (result == null) {
            return Reply(outgoing = emptyList(), finished = true)
        }
        sessionResult = result
        val id = (result["sessionId"] as? JsonPrimitive)?.contentOrNull
        sessionId = id
        val found = KiroCliSessionOptionsParser.parse(result = result) ?: notifiedOptions
        if (found != null) {
            options = found
            return deleteSession(sessionId = id)
        }
        if (id == null) {
            return Reply(outgoing = emptyList(), finished = true)
        }
        isAwaitingOptions = true
        return Reply(outgoing = emptyList(), finished = false)
    }

    /** Reads the options from a `session/update` `config_option_update`; every other notification is ignored. */
    private fun onNotification(method: String?, params: JsonObject?): Reply {
        val none = Reply(outgoing = emptyList(), finished = false)
        if (method != SESSION_UPDATE || options != null) {
            return none
        }
        val update = params?.get("update") as? JsonObject ?: return none
        if ((update["sessionUpdate"] as? JsonPrimitive)?.contentOrNull != CONFIG_OPTION_UPDATE) {
            return none
        }
        val knownSessionId = sessionId
        val updateSessionId = (params["sessionId"] as? JsonPrimitive)?.contentOrNull
        if (knownSessionId != null && updateSessionId != null && updateSessionId != knownSessionId) {
            return none
        }
        val parsed = KiroCliSessionOptionsParser.parse(result = update) ?: return none
        if (!isAwaitingOptions) {
            notifiedOptions = parsed
            return none
        }
        isAwaitingOptions = false
        options = parsed
        return deleteSession(sessionId = knownSessionId)
    }

    /**
     * Called by the caller when it waited long enough for the models while [isAwaitingOptions]: the options become the
     * `auto` fallback and the session is deleted. Does nothing otherwise.
     */
    fun onOptionsTimeout(): Reply {
        if (!isAwaitingOptions) {
            return Reply(outgoing = emptyList(), finished = false)
        }
        isAwaitingOptions = false
        usedFallback = true
        options = KiroCliSessionOptionsParser.autoFallback(result = sessionResult)
        return deleteSession(sessionId = sessionId)
    }

    private fun deleteSession(sessionId: String?): Reply {
        if (sessionId == null) {
            return Reply(outgoing = emptyList(), finished = true)
        }
        val deleteSession = request(
            id = DELETE_SESSION_ID,
            method = "session/delete",
            params = buildJsonObject { put(key = "sessionId", value = sessionId) }
        )
        return Reply(outgoing = listOf(deleteSession), finished = false)
    }

    private fun request(id: Int, method: String, params: JsonObject): String {
        return buildJsonObject {
            put(key = "jsonrpc", value = "2.0")
            put(key = "id", value = id)
            put(key = "method", value = method)
            put(key = "params", element = params)
        }.toString()
    }

    private fun parseObject(line: String): JsonObject? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{")) {
            return null
        }
        return try {
            Json.parseToJsonElement(trimmed) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        const val PROTOCOL_VERSION = 1
        const val CLIENT_NAME = "diffy"
        const val INITIALIZE_ID = 1
        const val NEW_SESSION_ID = 2
        const val DELETE_SESSION_ID = 3
        const val METHOD_NOT_FOUND = -32601
        const val SESSION_UPDATE = "session/update"
        const val CONFIG_OPTION_UPDATE = "config_option_update"
    }
}