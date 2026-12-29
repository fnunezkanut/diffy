package com.github.fnunezkanut.bbcloud.kiro.acp

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

@Tag("unit")
class AcpJsonRpcConnectionTest {
    private val written = CopyOnWriteArrayList<String>()
    private val notifications = CopyOnWriteArrayList<String>()

    private fun connection(onRequest: suspend (String, JsonObject?) -> JsonObject? = { _, _ -> null }): AcpJsonRpcConnection {
        return AcpJsonRpcConnection(
            writeLine = { line -> written.add(line) },
            onRequest = onRequest,
            onNotification = { method, _ -> notifications.add(method) }
        )
    }

    private fun sent(index: Int): JsonObject {
        return Json.parseToJsonElement(written[index]).jsonObject
    }

    private suspend fun awaitWritten(count: Int) {
        while (written.size < count) {
            yield()
        }
    }

    @Test
    fun `request - should match answers to requests even out of order`() {
        runBlocking {
            // GIVEN
            val connection = connection()

            // WHEN
            val first = async { connection.request(method = "a", params = JsonObject(emptyMap())) }
            val second = async { connection.request(method = "b", params = JsonObject(emptyMap())) }
            awaitWritten(count = 2)
            val idOfA = written.map { line -> Json.parseToJsonElement(line).jsonObject }
                .first { message -> message["method"]?.jsonPrimitive?.content == "a" }["id"]!!.jsonPrimitive.content
            val idOfB = if (idOfA == "1") "2" else "1"
            connection.onLine(line = """{"jsonrpc":"2.0","id":$idOfB,"result":{"name":"b"}}""")
            connection.onLine(line = """{"jsonrpc":"2.0","id":$idOfA,"result":{"name":"a"}}""")

            // THEN
            assertSoftly {
                first.await()["name"]?.jsonPrimitive?.content shouldBe "a"
                second.await()["name"]?.jsonPrimitive?.content shouldBe "b"
            }
        }
    }

    @Test
    fun `request - should throw the agent's error`() {
        runBlocking {
            // GIVEN
            val connection = connection()

            // WHEN
            val call = async { runCatching { connection.request(method = "session/new", params = JsonObject(emptyMap())) } }
            awaitWritten(count = 1)
            connection.onLine(line = """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"Not signed in"}}""")

            // THEN
            val error = call.await().exceptionOrNull() as AcpRequestException
            assertSoftly {
                error.code shouldBe -32000
                error.message shouldBe "Not signed in"
            }
        }
    }

    @Test
    fun `onLine - should answer agent requests and route notifications`() {
        runBlocking {
            // GIVEN
            val connection = connection(
                onRequest = { method, _ ->
                    if (method == "session/request_permission") buildJsonObject { put(key = "ok", value = true) } else null
                }
            )

            // WHEN
            connection.onLine(line = """{"jsonrpc":"2.0","id":"x1","method":"session/request_permission","params":{}}""")
            connection.onLine(line = """{"jsonrpc":"2.0","id":9,"method":"fs/read_text_file","params":{}}""")
            connection.onLine(line = """{"jsonrpc":"2.0","method":"session/update","params":{}}""")
            connection.onLine(line = "not json")

            // THEN
            assertSoftly {
                written shouldHaveSize 2
                sent(index = 0)["id"]?.jsonPrimitive?.content shouldBe "x1"
                sent(index = 0)["result"]?.jsonObject?.get("ok")?.jsonPrimitive?.content shouldBe "true"
                sent(index = 1)["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content shouldBe "-32601"
                notifications shouldBe listOf("session/update")
            }
        }
    }

    @Test
    fun `failAll - should fail every waiting request`() {
        runBlocking {
            // GIVEN
            val connection = connection()
            val call = async { runCatching { connection.request(method = "session/prompt", params = JsonObject(emptyMap())) } }
            awaitWritten(count = 1)

            // WHEN
            connection.failAll(cause = IOException("kiro-cli exited"))

            // THEN
            call.await().exceptionOrNull().shouldBeInstanceOf<IOException>()
        }
    }
}