package com.github.fnunezkanut.bbcloud.kiro.acp

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

@Tag("unit")
class KiroAcpPlanSessionTest {
    private val written = CopyOnWriteArrayList<String>()

    private val connection = AcpJsonRpcConnection(
        writeLine = { line -> written.add(line) },
        onRequest = { _, _ -> null },
        onNotification = { _, _ -> }
    )

    private suspend fun awaitWritten(count: Int) {
        while (written.size < count) {
            yield()
        }
    }

    private val ideServer = AcpHttpMcpServer(
        name = "intellij-ide",
        url = "http://127.0.0.1:64342/stream",
        headers = listOf(AcpHttpHeader(name = "IJ_MCP_SERVER_PROJECT_PATH", value = "/home/dev/my-repo"))
    )

    private suspend fun answer(index: Int, result: String) {
        val id = Json.parseToJsonElement(written[index]).jsonObject["id"]!!.jsonPrimitive.content
        connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    @Test
    fun `newSession - should send no MCP servers by default`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.newSession(cwd = Path.of("/home/dev/my-repo")) }
            awaitWritten(count = 1)
            answer(index = 0, result = """{"sessionId":"sess_1"}""")
            pending.await()
            val params = Json.parseToJsonElement(written.single()).jsonObject["params"]!!.jsonObject

            // THEN
            params["mcpServers"]!!.jsonArray.size shouldBe 0
        }
    }

    @Test
    fun `newSession - should send the IDE MCP server as an http server`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.newSession(cwd = Path.of("/home/dev/my-repo"), mcpServers = listOf(ideServer)) }
            awaitWritten(count = 1)
            answer(index = 0, result = """{"sessionId":"sess_1"}""")
            pending.await()
            val servers = Json.parseToJsonElement(written.single()).jsonObject["params"]!!.jsonObject["mcpServers"]!!.jsonArray

            // THEN
            val server = servers.single().jsonObject
            assertSoftly {
                server["type"]?.jsonPrimitive?.content shouldBe "http"
                server["name"]?.jsonPrimitive?.content shouldBe "intellij-ide"
                server["url"]?.jsonPrimitive?.content shouldBe "http://127.0.0.1:64342/stream"
                server["headers"]!!.jsonArray[0].jsonObject["name"]?.jsonPrimitive?.content shouldBe "IJ_MCP_SERVER_PROJECT_PATH"
                server["headers"]!!.jsonArray[0].jsonObject["value"]?.jsonPrimitive?.content shouldBe "/home/dev/my-repo"
            }
        }
    }

    @Test
    fun `loadSession - should send the given MCP servers`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.loadSession(sessionId = "sess_1", cwd = Path.of("/home/dev/my-repo"), mcpServers = listOf(ideServer)) }
            awaitWritten(count = 1)
            answer(index = 0, result = "{}")
            pending.await()
            val request = Json.parseToJsonElement(written.single()).jsonObject

            // THEN
            val server = request["params"]!!.jsonObject["mcpServers"]!!.jsonArray.single().jsonObject
            assertSoftly {
                request["method"]?.jsonPrimitive?.content shouldBe "session/load"
                server["type"]?.jsonPrimitive?.content shouldBe "http"
                server["name"]?.jsonPrimitive?.content shouldBe "intellij-ide"
            }
        }
    }

    @Test
    fun `initialize - should report whether kiro-cli accepts http MCP servers and images`() {
        runBlocking {
            // GIVEN
            val v3 = """"loadSession":true,"_meta":{"kiro":{}}"""
            val withHttp = """{"agentCapabilities":{$v3,"mcpCapabilities":{"http":true,"sse":true},"promptCapabilities":{"image":true}}}"""
            val withoutMcp = """{"agentCapabilities":{$v3}}"""
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val first = async { session.initialize(clientVersion = "1.0.0") }
            awaitWritten(count = 1)
            answer(index = 0, result = withHttp)
            val supportsHttp = first.await()
            val second = async { session.initialize(clientVersion = "1.0.0") }
            awaitWritten(count = 2)
            answer(index = 1, result = withoutMcp)
            val supportsHttpWithoutMcp = second.await()

            // THEN
            assertSoftly {
                supportsHttp.httpMcpServers shouldBe true
                supportsHttp.images shouldBe true
                supportsHttpWithoutMcp.httpMcpServers shouldBe false
                supportsHttpWithoutMcp.images shouldBe false
            }
        }
    }

    @Test
    fun `prompt - should send the text block first and one block per image`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)
            val image = AcpPromptImage(mimeType = "image/png", base64Data = "AAA=", uri = "file:///tmp/a.png")

            // WHEN
            val pending = async { session.prompt(sessionId = "sess_1", text = "Hi", images = listOf(image, image)) }
            awaitWritten(count = 1)
            answer(index = 0, result = """{"stopReason":"end_turn"}""")
            pending.await()
            val blocks = Json.parseToJsonElement(written.single()).jsonObject["params"]!!.jsonObject["prompt"]!!.jsonArray

            // THEN
            assertSoftly {
                blocks.size shouldBe 3
                blocks[0].jsonObject["type"]?.jsonPrimitive?.content shouldBe "text"
                blocks[1].jsonObject["type"]?.jsonPrimitive?.content shouldBe "image"
                blocks[1].jsonObject["mimeType"]?.jsonPrimitive?.content shouldBe "image/png"
                blocks[1].jsonObject["data"]?.jsonPrimitive?.content shouldBe "AAA="
                blocks[2].jsonObject["uri"]?.jsonPrimitive?.content shouldBe "file:///tmp/a.png"
            }
        }
    }

    @Test
    fun `prompt - should keep one text block without images`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.prompt(sessionId = "sess_1", text = "Hi") }
            awaitWritten(count = 1)
            answer(index = 0, result = """{"stopReason":"end_turn"}""")
            pending.await()
            val blocks = Json.parseToJsonElement(written.single()).jsonObject["params"]!!.jsonObject["prompt"]!!.jsonArray

            // THEN
            blocks.size shouldBe 1
        }
    }

    @Test
    fun `newSession - should return the session id when the result has no model option`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.newSession(cwd = Path.of("/home/dev/.worktrees/my-repo--JIRA-123")) }
            awaitWritten(count = 1)
            val request = Json.parseToJsonElement(written.single()).jsonObject
            val id = request["id"]!!.jsonPrimitive.content
            val configOptions = """[{"type":"select","id":"mode","currentValue":"vibe","options":[]}]"""
            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"result":{"sessionId":"sess_1","configOptions":$configOptions}}""")
            val sessionId = pending.await()

            // THEN
            assertSoftly {
                request["method"]?.jsonPrimitive?.content shouldBe "session/new"
                sessionId shouldBe "sess_1"
            }
        }
    }

    @Test
    fun `newSession - should throw KiroCliNotLoggedInException when kiro-cli needs a login`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { runCatching { session.newSession(cwd = Path.of("/home/dev/my-repo")) } }
            awaitWritten(count = 1)
            val id = Json.parseToJsonElement(written.single()).jsonObject["id"]!!.jsonPrimitive.content
            connection.onLine(
                line = """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"Authentication required. Not logged in."}}"""
            )
            val failure = pending.await().exceptionOrNull()

            // THEN
            failure.shouldBeInstanceOf<KiroCliNotLoggedInException>()
        }
    }

    @Test
    fun `newSession - should keep other errors as AcpRequestException`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { runCatching { session.newSession(cwd = Path.of("/home/dev/my-repo")) } }
            awaitWritten(count = 1)
            val id = Json.parseToJsonElement(written.single()).jsonObject["id"]!!.jsonPrimitive.content
            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"error":{"code":-32603,"message":"Internal error"}}""")
            val failure = pending.await().exceptionOrNull()

            // THEN
            failure.shouldBeInstanceOf<AcpRequestException>().code shouldBe -32603
        }
    }

    @Test
    fun `rename - should send the title with kiro-cli's rename method`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.rename(sessionId = "sess_1", title = "JIRA-123.plan") }
            awaitWritten(count = 1)
            val request = Json.parseToJsonElement(written.single()).jsonObject
            connection.onLine(line = """{"jsonrpc":"2.0","id":${request["id"]!!.jsonPrimitive.content},"result":{"success":true}}""")
            pending.await()

            // THEN
            val params = request["params"]!!.jsonObject
            assertSoftly {
                request["method"]?.jsonPrimitive?.content shouldBe "_kiro/session/rename"
                params["sessionId"]?.jsonPrimitive?.content shouldBe "sess_1"
                params["title"]?.jsonPrimitive?.content shouldBe "JIRA-123.plan"
            }
        }
    }

    @Test
    fun `rename - should ignore Method not found`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.rename(sessionId = "sess_1", title = "JIRA-123.plan") }
            awaitWritten(count = 1)
            val id = Json.parseToJsonElement(written.single()).jsonObject["id"]!!.jsonPrimitive.content
            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"Method not found"}}""")

            // THEN
            pending.await() shouldBe Unit
        }
    }

    @Test
    fun `compact - should send the session id with kiro-cli's compact method`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.compact(sessionId = "sess_1") }
            awaitWritten(count = 1)
            val request = Json.parseToJsonElement(written.single()).jsonObject
            connection.onLine(line = """{"jsonrpc":"2.0","id":${request["id"]!!.jsonPrimitive.content},"result":{"success":true}}""")
            val compacted = pending.await()

            // THEN
            assertSoftly {
                request["method"]?.jsonPrimitive?.content shouldBe "_kiro/session/compact"
                request["params"]!!.jsonObject["sessionId"]?.jsonPrimitive?.content shouldBe "sess_1"
                compacted shouldBe true
            }
        }
    }

    @Test
    fun `compact - should return false when kiro-cli refuses`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.compact(sessionId = "sess_1") }
            awaitWritten(count = 1)
            val id = Json.parseToJsonElement(written.single()).jsonObject["id"]!!.jsonPrimitive.content
            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"Method not found"}}""")

            // THEN
            pending.await() shouldBe false
        }
    }

    @Test
    fun `configure - should turn autopilot on when asked`() {
        runBlocking {
            // GIVEN
            val session = KiroAcpPlanSession(connection = connection)

            // WHEN
            val pending = async { session.configure(sessionId = "sess_1", model = null, effort = null, memoryReflection = null, autopilot = true) }
            awaitWritten(count = 1)
            val mode = Json.parseToJsonElement(written[0]).jsonObject
            connection.onLine(line = """{"jsonrpc":"2.0","id":${mode["id"]!!.jsonPrimitive.content},"result":{}}""")
            awaitWritten(count = 2)
            val autopilot = Json.parseToJsonElement(written[1]).jsonObject
            connection.onLine(line = """{"jsonrpc":"2.0","id":${autopilot["id"]!!.jsonPrimitive.content},"result":{}}""")
            pending.await()

            // THEN
            val params = autopilot["params"]!!.jsonObject
            assertSoftly {
                params["configId"]?.jsonPrimitive?.content shouldBe "autopilot"
                params["value"]?.jsonPrimitive?.content shouldBe "on"
            }
        }
    }

    @Test
    fun `parseSessionList - should keep only the work tree's sessions`() {
        // GIVEN
        val result = Json.parseToJsonElement(
            """
            {"sessions":[
              {"sessionId":"s1","cwd":"/home/dev/.worktrees/my-repo--JIRA-123","title":"JIRA-123.plan","updatedAt":"2026-12-27T20:00:00.000Z"},
              {"sessionId":"s2","cwd":"/home/dev/.worktrees/my-repo--JIRA-123/","title":"New Session","updatedAt":"2026-12-27T21:00:00.000Z"},
              {"sessionId":"s3","cwd":"/home/dev/other","title":"JIRA-123.plan","updatedAt":"2026-12-27T22:00:00.000Z"},
              {"cwd":"/home/dev/.worktrees/my-repo--JIRA-123","title":"no id"}
            ]}
            """.trimIndent()
        ).jsonObject

        // WHEN
        val sessions = parseSessionList(listResult = result, cwd = "/home/dev/.worktrees/my-repo--JIRA-123")

        // THEN
        sessions shouldBe listOf(
            KiroSessionSummary(
                sessionId = "s1",
                cwd = "/home/dev/.worktrees/my-repo--JIRA-123",
                title = "JIRA-123.plan",
                updatedAt = "2026-12-27T20:00:00.000Z"
            ),
            KiroSessionSummary(
                sessionId = "s2",
                cwd = "/home/dev/.worktrees/my-repo--JIRA-123/",
                title = "New Session",
                updatedAt = "2026-12-27T21:00:00.000Z"
            )
        )
    }
}