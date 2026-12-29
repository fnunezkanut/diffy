package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliOptionsHandshakeTest {
    private fun parse(line: String): JsonObject {
        return Json.parseToJsonElement(line).jsonObject
    }

    private val sessionResult =
        """
        {"jsonrpc":"2.0","id":2,"result":{"sessionId":"sess_1","configOptions":[
          {"type":"select","id":"model","currentValue":"opus","options":[
            {"value":"opus","name":"opus","description":"Opus","_meta":{"kiro":{"hasEffort":true,"effortLevels":["low","high"],"defaultEffortLevel":"high"}}}
          ]}
        ]}}
        """.trimIndent().replace("\n", "")

    @Nested
    inner class Exchange {
        @Test
        fun `onLine - should initialize, create a session, read its options and delete it`() {
            // GIVEN
            val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")

            // WHEN
            val initialize = parse(line = handshake.start())
            val afterInitialize =
                handshake.onLine(
                    line = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"_meta":{"kiro":{}}}}}"""
                )
            val afterNotification = handshake.onLine(line = """{"jsonrpc":"2.0","method":"_kiro/sandbox/status","params":{}}""")
            val afterSession = handshake.onLine(line = sessionResult)
            val afterDelete = handshake.onLine(line = """{"jsonrpc":"2.0","id":3,"result":{}}""")

            // THEN
            val newSession = parse(line = afterInitialize.outgoing.single())
            val deleteSession = parse(line = afterSession.outgoing.single())
            assertSoftly {
                initialize["method"]?.jsonPrimitive?.content shouldBe "initialize"
                initialize["params"]?.jsonObject?.get("clientInfo")?.jsonObject?.get("name")?.jsonPrimitive?.content shouldBe "diffy"
                newSession["method"]?.jsonPrimitive?.content shouldBe "session/new"
                newSession["params"]?.jsonObject?.get("cwd")?.jsonPrimitive?.content shouldBe "/tmp/probe"
                afterNotification.outgoing.shouldBeEmpty()
                afterNotification.finished shouldBe false
                deleteSession["method"]?.jsonPrimitive?.content shouldBe "session/delete"
                deleteSession["params"]?.jsonObject?.get("sessionId")?.jsonPrimitive?.content shouldBe "sess_1"
                afterSession.finished shouldBe false
                afterDelete.finished shouldBe true
                handshake.options?.defaultModelId shouldBe "opus"
                handshake.needsUpdate shouldBe false
            }
        }

        @Test
        fun `onLine - should refuse a request from the agent without ending the exchange`() {
            // GIVEN
            val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")
            handshake.start()

            // WHEN
            val reply = handshake.onLine(line = """{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{}}""")

            // THEN
            val refusal = parse(line = reply.outgoing.single())
            assertSoftly {
                refusal["id"]?.jsonPrimitive?.content shouldBe "7"
                refusal["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content shouldBe "-32601"
                reply.finished shouldBe false
            }
        }
    }

    private val v3Initialized =
        """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"_meta":{"kiro":{}}}}}"""

    private val sessionResultWithoutModels =
        """
        {"jsonrpc":"2.0","id":2,"result":{"sessionId":"sess_1","configOptions":[
          {"type":"select","id":"mode","currentValue":"vibe","options":[{"value":"vibe","name":"Default"}]},
          {"type":"select","id":"memoryReflection","currentValue":"on","options":[{"value":"on"},{"value":"off"}]}
        ]}}
        """.trimIndent().replace("\n", "")

    private fun configOptionUpdate(sessionId: String): String {
        return """
            {"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$sessionId","update":{
              "sessionUpdate":"config_option_update","configOptions":[
                {"type":"select","id":"model","currentValue":"auto","options":[
                  {"value":"auto","name":"auto","description":"Chosen by task","_meta":{"kiro":{"hasEffort":false}}},
                  {"value":"opus","name":"opus","description":"Opus","_meta":{"kiro":{"hasEffort":true,"effortLevels":["low","high"],"defaultEffortLevel":"high"}}}
                ]},
                {"type":"select","id":"memoryReflection","currentValue":"on","options":[{"value":"on"},{"value":"off"}]}
              ]}}}
            """.trimIndent().replace("\n", "")
    }

    private fun startedHandshake(): KiroCliOptionsHandshake {
        val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")
        handshake.start()
        handshake.onLine(line = v3Initialized)
        return handshake
    }

    @Nested
    inner class LateModels {
        @Test
        fun `onLine - should read the models from a config_option_update that arrives after the session_new result`() {
            // GIVEN
            val handshake = startedHandshake()

            // WHEN
            val afterSession = handshake.onLine(line = sessionResultWithoutModels)
            val awaiting = handshake.isAwaitingOptions
            val optionsBeforeUpdate = handshake.options
            val afterUpdate = handshake.onLine(line = configOptionUpdate(sessionId = "sess_1"))
            val afterDelete = handshake.onLine(line = """{"jsonrpc":"2.0","id":3,"result":{}}""")

            // THEN
            val deleteSession = parse(line = afterUpdate.outgoing.single())
            assertSoftly {
                afterSession.outgoing.shouldBeEmpty()
                afterSession.finished shouldBe false
                awaiting shouldBe true
                optionsBeforeUpdate.shouldBeNull()
                deleteSession["method"]?.jsonPrimitive?.content shouldBe "session/delete"
                deleteSession["params"]?.jsonObject?.get("sessionId")?.jsonPrimitive?.content shouldBe "sess_1"
                afterUpdate.finished shouldBe false
                afterDelete.finished shouldBe true
                handshake.options?.models?.map { model -> model.id } shouldBe listOf("auto", "opus")
                handshake.options?.isFallback shouldBe false
                handshake.isAwaitingOptions shouldBe false
                handshake.usedFallback shouldBe false
                handshake.needsUpdate shouldBe false
            }
        }

        @Test
        fun `onLine - should use a config_option_update that arrives before the session_new result`() {
            // GIVEN
            val handshake = startedHandshake()

            // WHEN
            val afterUpdate = handshake.onLine(line = configOptionUpdate(sessionId = "sess_1"))
            val afterSession = handshake.onLine(line = sessionResultWithoutModels)

            // THEN
            val deleteSession = parse(line = afterSession.outgoing.single())
            assertSoftly {
                afterUpdate.outgoing.shouldBeEmpty()
                afterUpdate.finished shouldBe false
                deleteSession["method"]?.jsonPrimitive?.content shouldBe "session/delete"
                handshake.options?.defaultModelId shouldBe "auto"
                handshake.isAwaitingOptions shouldBe false
            }
        }

        @Test
        fun `onLine - should ignore session updates of other kinds and other sessions`() {
            // GIVEN
            val handshake = startedHandshake()
            handshake.onLine(line = sessionResultWithoutModels)

            // WHEN
            val replies = listOf(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"sess_1","update":{"sessionUpdate":"agent_message_chunk","content":{"text":"hi"}}}}""",
                configOptionUpdate(sessionId = "sess_other")
            ).map { line -> handshake.onLine(line = line) }

            // THEN
            assertSoftly {
                replies.all { reply -> reply.outgoing.isEmpty() && !reply.finished } shouldBe true
                handshake.options.shouldBeNull()
                handshake.isAwaitingOptions shouldBe true
                handshake.needsUpdate shouldBe false
            }
        }

        @Test
        fun `onOptionsTimeout - should fall back to the auto model and delete the session`() {
            // GIVEN
            val handshake = startedHandshake()
            handshake.onLine(line = sessionResultWithoutModels)

            // WHEN
            val reply = handshake.onOptionsTimeout()

            // THEN
            val deleteSession = parse(line = reply.outgoing.single())
            val options = handshake.options
            assertSoftly {
                deleteSession["method"]?.jsonPrimitive?.content shouldBe "session/delete"
                deleteSession["params"]?.jsonObject?.get("sessionId")?.jsonPrimitive?.content shouldBe "sess_1"
                reply.finished shouldBe false
                options?.models?.map { model -> model.id } shouldBe listOf("auto")
                options?.defaultModelId shouldBe "auto"
                options?.memoryReflection shouldBe true
                options?.isFallback shouldBe true
                handshake.usedFallback shouldBe true
                handshake.isAwaitingOptions shouldBe false
                handshake.needsUpdate shouldBe false
            }
        }

        @Test
        fun `onOptionsTimeout - should do nothing when no options are awaited`() {
            // GIVEN
            val beforeSession = startedHandshake()
            val withOptions = startedHandshake()
            withOptions.onLine(line = sessionResult)

            // WHEN
            val replies = listOf(beforeSession.onOptionsTimeout(), withOptions.onOptionsTimeout())

            // THEN
            assertSoftly {
                replies.all { reply -> reply.outgoing.isEmpty() && !reply.finished } shouldBe true
                beforeSession.options.shouldBeNull()
                beforeSession.usedFallback shouldBe false
                withOptions.options?.defaultModelId shouldBe "opus"
                withOptions.usedFallback shouldBe false
            }
        }
    }

    @Nested
    inner class Failures {
        @Test
        fun `onLine - should finish without options when initialize fails`() {
            // GIVEN
            val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")
            handshake.start()

            // WHEN
            val reply = handshake.onLine(line = """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"not signed in"}}""")

            // THEN
            assertSoftly {
                reply.finished shouldBe true
                reply.outgoing.shouldBeEmpty()
                handshake.options.shouldBeNull()
            }
        }

        @Test
        fun `onLine - should report notLoggedIn when session_new needs authentication`() {
            // GIVEN
            val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")
            handshake.start()
            handshake.onLine(
                line = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"_meta":{"kiro":{}}}}}"""
            )

            // WHEN
            val reply = handshake.onLine(
                line = """{"jsonrpc":"2.0","id":2,"error":{"code":-32000,"message":"Authentication required. Not logged in. """ +
                    """Set the KIRO_API_KEY environment variable or run `kiro-cli login` first. Then reconnect to start the Kiro agent."}}"""
            )

            // THEN
            assertSoftly {
                reply.finished shouldBe true
                handshake.options.shouldBeNull()
                handshake.notLoggedIn shouldBe true
                handshake.needsUpdate shouldBe false
            }
        }

        @Test
        fun `onLine - should report needsUpdate when kiro-cli runs the v2 engine`() {
            // GIVEN
            val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")
            handshake.start()

            // WHEN
            val reply = handshake.onLine(line = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":true}}}""")

            // THEN
            assertSoftly {
                reply.finished shouldBe true
                reply.outgoing.shouldBeEmpty()
                handshake.needsUpdate shouldBe true
            }
        }

        @Test
        fun `onLine - should ignore lines that are not JSON objects`() {
            // GIVEN
            val handshake = KiroCliOptionsHandshake(cwd = "/tmp/probe", clientVersion = "1.28.0")
            handshake.start()

            // WHEN
            val replies = listOf("starting...", "{not json", "").map { line -> handshake.onLine(line = line) }

            // THEN
            assertSoftly {
                replies shouldHaveSize 3
                replies.all { reply -> reply.outgoing.isEmpty() && !reply.finished } shouldBe true
            }
        }
    }
}