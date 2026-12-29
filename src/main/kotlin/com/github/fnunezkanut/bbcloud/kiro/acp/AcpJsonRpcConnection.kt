package com.github.fnunezkanut.bbcloud.kiro.acp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A JSON-RPC error answer from the agent. */
class AcpRequestException(val code: Int?, message: String) : Exception(message)

/**
 * JSON-RPC 2.0 over lines, as ACP uses it on the agent's stdin and stdout. [request] waits for the matching answer,
 * [onLine] routes each incoming line: requests from the agent go to [onRequest] (null answers "Method not found"),
 * notifications to [onNotification], answers to the waiting [request]. It does no I/O itself.
 */
internal class AcpJsonRpcConnection(
    private val writeLine: (String) -> Unit,
    private val onRequest: suspend (method: String, params: JsonObject?) -> JsonObject?,
    private val onNotification: (method: String, params: JsonObject?) -> Unit
) {
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
    private val writeLock = Any()

    suspend fun request(method: String, params: JsonObject): JsonObject {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        try {
            send(
                message = buildJsonObject {
                    put(key = "jsonrpc", value = "2.0")
                    put(key = "id", value = id)
                    put(key = "method", value = method)
                    put(key = "params", element = params)
                }
            )
            return deferred.await()
        } finally {
            pending.remove(id)
        }
    }

    fun notify(method: String, params: JsonObject) {
        send(
            message = buildJsonObject {
                put(key = "jsonrpc", value = "2.0")
                put(key = "method", value = method)
                put(key = "params", element = params)
            }
        )
    }

    suspend fun onLine(line: String) {
        val message = parseObject(line = line) ?: return
        val method = (message["method"] as? JsonPrimitive)?.contentOrNull
        val id = message["id"]
        val params = message["params"] as? JsonObject
        when {
            method != null && id != null -> answer(id = id, result = onRequest(method, params))
            method != null -> onNotification(method, params)
            id != null -> complete(id = id, message = message)
        }
    }

    /** Fails every waiting [request], for example when the agent process exits. */
    fun failAll(cause: Throwable) {
        pending.values.forEach { deferred -> deferred.completeExceptionally(cause) }
        pending.clear()
    }

    private fun complete(id: JsonElement, message: JsonObject) {
        val key = (id as? JsonPrimitive)?.intOrNull ?: return
        val deferred = pending[key] ?: return
        val error = message["error"] as? JsonObject
        if (error != null) {
            val code = (error["code"] as? JsonPrimitive)?.intOrNull
            val text = (error["message"] as? JsonPrimitive)?.contentOrNull ?: "Unknown error"
            deferred.completeExceptionally(AcpRequestException(code = code, message = text))
            return
        }
        deferred.complete(message["result"] as? JsonObject ?: JsonObject(emptyMap()))
    }

    private fun answer(id: JsonElement, result: JsonObject?) {
        val reply = buildJsonObject {
            put(key = "jsonrpc", value = "2.0")
            put(key = "id", element = id)
            if (result == null) {
                putJsonObject(key = "error") {
                    put(key = "code", value = METHOD_NOT_FOUND)
                    put(key = "message", value = "Method not found")
                }
            } else {
                put(key = "result", element = result)
            }
        }
        send(message = reply)
    }

    private fun send(message: JsonObject) {
        synchronized(writeLock) {
            writeLine(message.toString())
        }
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
        const val METHOD_NOT_FOUND = -32601
    }
}