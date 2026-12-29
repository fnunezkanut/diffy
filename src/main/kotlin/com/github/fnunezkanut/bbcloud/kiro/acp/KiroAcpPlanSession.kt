package com.github.fnunezkanut.bbcloud.kiro.acp

import com.github.fnunezkanut.bbcloud.kiro.isKiroAuthRequired
import com.intellij.openapi.diagnostic.logger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** kiro-cli does not run the v3 engine, so the Plan step cannot use it. */
class KiroCliNeedsUpdateException : Exception("kiro-cli does not run the v3 engine")

/** kiro-cli refused the session because it is not logged in to Kiro. */
class KiroCliNotLoggedInException(cause: Throwable? = null) : Exception("kiro-cli is not logged in to Kiro", cause)

/**
 * The ACP calls of a work thread turn over a [connection]. [configure] puts the session in Default mode (the `plan` mode
 * refuses to edit files) and, for Plan and Clarify turns, Supervised (`autopilot` off), so kiro-cli asks to accept its
 * file changes at the end of the turn; Implement turns run with autopilot on. [compact] summarizes the conversation with
 * kiro-cli's `_kiro/session/compact` extension method, because ACP has no way to clear it.
 */
internal class KiroAcpPlanSession(private val connection: AcpJsonRpcConnection) {
    /** Sends [method] and turns kiro-cli's "Authentication required" error into [KiroCliNotLoggedInException]. */
    private suspend fun requestNeedingLogin(method: String, params: JsonObject): JsonObject {
        try {
            return connection.request(method = method, params = params)
        } catch (exception: AcpRequestException) {
            if (isKiroAuthRequired(code = exception.code, message = exception.message)) {
                throw KiroCliNotLoggedInException(cause = exception)
            }
            throw exception
        }
    }

    /**
     * Throws [KiroCliNeedsUpdateException] when the agent is not the kiro-cli v3 engine. Returns whether the agent
     * accepts HTTP MCP servers in `session/new` and `session/load` (`agentCapabilities.mcpCapabilities.http`) and image
     * blocks in `session/prompt` (`agentCapabilities.promptCapabilities.image`).
     */
    suspend fun initialize(clientVersion: String): KiroAgentCapabilities {
        val result = connection.request(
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
        if (!isV3Engine(initializeResult = result)) {
            throw KiroCliNeedsUpdateException()
        }
        return KiroAgentCapabilities(
            httpMcpServers = supportsHttpMcpServers(initializeResult = result),
            images = supportsImagePrompts(initializeResult = result)
        )
    }

    /**
     * Creates a session in [cwd] and returns its id. The result may lack the `model` option (kiro-cli 3.13 can send it
     * in a later `config_option_update`); [configure] sets the model through `session/set_config_option` either way.
     * Throws [KiroCliNotLoggedInException] when kiro-cli is not logged in to Kiro. [mcpServers] are added to the
     * session only (kiro-cli does not store them with it).
     */
    suspend fun newSession(cwd: Path, mcpServers: List<AcpHttpMcpServer> = emptyList()): String {
        val result = requestNeedingLogin(method = "session/new", params = sessionParams(cwd = cwd, mcpServers = mcpServers))
        return (result["sessionId"] as? JsonPrimitive)?.contentOrNull ?: throw AcpRequestException(code = null, message = "No session id")
    }

    /**
     * Replays [sessionId]; its updates arrive as notifications before this returns. Throws
     * [KiroCliNotLoggedInException] when kiro-cli is not logged in to Kiro. [mcpServers] are added for this load only.
     */
    suspend fun loadSession(sessionId: String, cwd: Path, mcpServers: List<AcpHttpMcpServer> = emptyList()) {
        requestNeedingLogin(
            method = "session/load",
            params = buildJsonObject {
                put(key = "sessionId", value = sessionId)
                put(key = "cwd", value = cwd.toString())
                putMcpServers(mcpServers = mcpServers)
            }
        )
    }

    /**
     * Applies a turn's settings. Model, effort and memory are best effort; mode and autopilot are required. [autopilot]
     * true lets kiro-cli apply changes without the end-of-turn approval (Implement turns).
     */
    suspend fun configure(sessionId: String, model: String?, effort: String?, memoryReflection: Boolean?, autopilot: Boolean) {
        setOption(sessionId = sessionId, configId = "mode", value = DEFAULT_MODE)
        var configOptions: JsonElement? = null
        if (model != null) {
            configOptions = setOptionBestEffort(sessionId = sessionId, configId = MODEL_OPTION, value = model)?.get("configOptions")
        }
        if (effort != null && optionValues(configOptions = configOptions, id = EFFORT_OPTION)?.contains(effort) == true) {
            setOptionBestEffort(sessionId = sessionId, configId = EFFORT_OPTION, value = effort)
        }
        if (memoryReflection != null) {
            setOptionBestEffort(sessionId = sessionId, configId = "memoryReflection", value = if (memoryReflection) ON else OFF)
        }
        setOption(sessionId = sessionId, configId = "autopilot", value = if (autopilot) ON else OFF)
    }

    /**
     * Summarizes the conversation of [sessionId] with kiro-cli's `_kiro/session/compact` extension method (not part of
     * ACP); true when kiro-cli reports success. Best effort: a refusal is logged and returns false.
     */
    suspend fun compact(sessionId: String): Boolean {
        return try {
            val result = connection.request(method = COMPACT_METHOD, params = buildJsonObject { put(key = "sessionId", value = sessionId) })
            (result["success"] as? JsonPrimitive)?.contentOrNull == "true"
        } catch (exception: AcpRequestException) {
            LOG.warn("kiro-cli refused to compact the session (code ${exception.code})")
            false
        }
    }

    /** Sends [text] followed by one image block per entry of [images] and returns the stop reason once the turn ends. */
    suspend fun prompt(sessionId: String, text: String, images: List<AcpPromptImage> = emptyList()): String {
        LOG.debug("Sending a prompt with ${images.size} images")
        val result = connection.request(
            method = "session/prompt",
            params = buildJsonObject {
                put(key = "sessionId", value = sessionId)
                putJsonArray(key = "prompt") {
                    add(
                        buildJsonObject {
                            put(key = "type", value = "text")
                            put(key = "text", value = text)
                        }
                    )
                    images.forEach { image -> add(image.toJson()) }
                }
            }
        )
        return (result["stopReason"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    /**
     * Sets the title of [sessionId] with kiro-cli's `_kiro/session/rename` extension method (not part of ACP). Best
     * effort: a refusal, for example "Method not found" from an older kiro-cli, is logged and ignored.
     */
    suspend fun rename(sessionId: String, title: String) {
        try {
            connection.request(
                method = RENAME_METHOD,
                params = buildJsonObject {
                    put(key = "sessionId", value = sessionId)
                    put(key = "title", value = title)
                }
            )
        } catch (exception: AcpRequestException) {
            LOG.warn("kiro-cli refused to rename the session (code ${exception.code})")
        }
    }

    /** Deletes [sessionId] (`session/delete`). Best effort: a refusal is logged and returns false. */
    suspend fun deleteSession(sessionId: String): Boolean {
        return try {
            connection.request(method = "session/delete", params = buildJsonObject { put(key = "sessionId", value = sessionId) })
            true
        } catch (exception: AcpRequestException) {
            LOG.debug("kiro-cli refused to delete a session (code ${exception.code})", exception)
            false
        }
    }

    /** The sessions kiro-cli keeps for [cwd] (`session/list`); empty when kiro-cli refuses the request. */
    suspend fun listSessions(cwd: Path): List<KiroSessionSummary> {
        return try {
            val result = connection.request(method = "session/list", params = buildJsonObject { put(key = "cwd", value = cwd.toString()) })
            parseSessionList(listResult = result, cwd = cwd.toString())
        } catch (exception: AcpRequestException) {
            LOG.debug("kiro-cli refused to list its sessions (code ${exception.code})", exception)
            emptyList()
        }
    }

    fun cancel(sessionId: String) {
        connection.notify(method = "session/cancel", params = buildJsonObject { put(key = "sessionId", value = sessionId) })
    }

    private suspend fun setOption(sessionId: String, configId: String, value: String): JsonObject {
        return connection.request(
            method = "session/set_config_option",
            params = buildJsonObject {
                put(key = "sessionId", value = sessionId)
                put(key = "configId", value = configId)
                put(key = "value", value = value)
            }
        )
    }

    private suspend fun setOptionBestEffort(sessionId: String, configId: String, value: String): JsonObject? {
        return try {
            setOption(sessionId = sessionId, configId = configId, value = value)
        } catch (exception: AcpRequestException) {
            LOG.warn("kiro-cli refused the $configId setting (code ${exception.code}); it keeps its default")
            null
        }
    }

    private companion object {
        val LOG = logger<KiroAcpPlanSession>()
        const val PROTOCOL_VERSION = 1
        const val CLIENT_NAME = "diffy"
        const val DEFAULT_MODE = "vibe"
        const val MODEL_OPTION = "model"
        const val RENAME_METHOD = "_kiro/session/rename"
        const val COMPACT_METHOD = "_kiro/session/compact"
        const val EFFORT_OPTION = "effortLevel"
        const val ON = "on"
        const val OFF = "off"

        fun sessionParams(cwd: Path, mcpServers: List<AcpHttpMcpServer>): JsonObject {
            return buildJsonObject {
                put(key = "cwd", value = cwd.toString())
                putMcpServers(mcpServers = mcpServers)
            }
        }

        fun JsonObjectBuilder.putMcpServers(mcpServers: List<AcpHttpMcpServer>) {
            putJsonArray(key = "mcpServers") {
                mcpServers.forEach { server -> add(server.toJson()) }
            }
        }
    }
}

/** True when an `initialize` result comes from the kiro-cli v3 engine, which reports Kiro metadata and session loading. */
internal fun isV3Engine(initializeResult: JsonObject): Boolean {
    val capabilities = initializeResult["agentCapabilities"] as? JsonObject ?: return false
    val kiroMeta = (capabilities["_meta"] as? JsonObject)?.get("kiro")
    val loadSession = (capabilities["loadSession"] as? JsonPrimitive)?.contentOrNull == "true"
    return kiroMeta is JsonObject && loadSession
}

/** True when an `initialize` result says the agent accepts HTTP MCP servers (`agentCapabilities.mcpCapabilities.http`). */
internal fun supportsHttpMcpServers(initializeResult: JsonObject): Boolean {
    val capabilities = initializeResult["agentCapabilities"] as? JsonObject ?: return false
    val mcpCapabilities = capabilities["mcpCapabilities"] as? JsonObject ?: return false
    return (mcpCapabilities["http"] as? JsonPrimitive)?.contentOrNull == "true"
}

/** True when an `initialize` result says the agent accepts image prompts (`agentCapabilities.promptCapabilities.image`). */
internal fun supportsImagePrompts(initializeResult: JsonObject): Boolean {
    val capabilities = initializeResult["agentCapabilities"] as? JsonObject ?: return false
    val promptCapabilities = capabilities["promptCapabilities"] as? JsonObject ?: return false
    return (promptCapabilities["image"] as? JsonPrimitive)?.contentOrNull == "true"
}

/** The values of the select config option [id], or null when [configOptions] has no such option. */
internal fun optionValues(configOptions: JsonElement?, id: String): List<String>? {
    val option = (configOptions as? JsonArray)
        ?.mapNotNull { element -> element as? JsonObject }
        ?.firstOrNull { element -> (element["id"] as? JsonPrimitive)?.contentOrNull == id }
        ?: return null
    return (option["options"] as? JsonArray)
        ?.mapNotNull { value -> ((value as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
}

/** The `sessions` of a `session/list` result whose `cwd` is [cwd] (compared as normalized paths). */
internal fun parseSessionList(listResult: JsonObject, cwd: String): List<KiroSessionSummary> {
    val wanted = normalizedPath(path = cwd)
    return (listResult["sessions"] as? JsonArray)
        ?.mapNotNull { element -> element as? JsonObject }
        ?.mapNotNull { session ->
            val sessionId = (session["sessionId"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val sessionCwd = (session["cwd"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            KiroSessionSummary(
                sessionId = sessionId,
                cwd = sessionCwd,
                title = (session["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                updatedAt = (session["updatedAt"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            )
        }
        ?.filter { session -> normalizedPath(path = session.cwd) == wanted }
        .orEmpty()
}

private fun normalizedPath(path: String): String {
    return try {
        Path.of(path).toAbsolutePath().normalize().toString()
    } catch (_: InvalidPathException) {
        path
    }
}