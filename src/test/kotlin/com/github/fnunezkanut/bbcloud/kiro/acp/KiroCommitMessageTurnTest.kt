package com.github.fnunezkanut.bbcloud.kiro.acp

import com.github.fnunezkanut.bbcloud.kiro.KiroCliModel
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Tag("unit")
class KiroCommitMessageTurnTest {
    private val initializeResult = """{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"_meta":{"kiro":{}}}}"""

    private fun update(sessionId: String, update: String): String {
        return """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$sessionId","update":$update}}"""
    }

    private fun chunk(text: String, sessionId: String = "sess_1"): String {
        return update(sessionId = sessionId, update = """{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"$text"}}""")
    }

    private fun configUpdate(vararg modelIds: String): String {
        val options = modelIds.joinToString(separator = ",") { id -> """{"value":"$id","name":"$id"}""" }
        return update(
            sessionId = "sess_1",
            update = """{"sessionUpdate":"config_option_update","configOptions":[{"id":"model","currentValue":"auto","options":[$options]}]}"""
        )
    }

    /** What the scripted agent sends: lines fed before the `session/new` answer, that answer, and lines fed during the prompt. */
    private class Script(
        val beforeNewSession: List<String> = emptyList(),
        val newSessionAnswer: (id: String) -> String = { id -> """{"jsonrpc":"2.0","id":$id,"result":{"sessionId":"sess_1"}}""" },
        val duringPrompt: List<String> = emptyList()
    )

    private class Outcome(val reply: Result<String>, val written: List<JsonObject>) {
        fun requests(method: String): List<JsonObject> {
            return written.filter { message -> message["method"]?.jsonPrimitive?.contentOrNull == method }
        }

        fun configValue(configId: String): String? {
            return requests(method = "session/set_config_option")
                .map { message -> message["params"]!!.jsonObject }
                .lastOrNull { params -> params["configId"]?.jsonPrimitive?.content == configId }
                ?.get("value")
                ?.jsonPrimitive
                ?.content
        }
    }

    private fun runTurn(script: Script, cachedModels: List<KiroCliModel>? = null, optionsWait: Duration = 1.seconds): Outcome {
        return runBlocking {
            val lines = Channel<String>(capacity = Channel.UNLIMITED)
            val written = CopyOnWriteArrayList<String>()
            var turn: KiroCommitMessageTurn? = null
            val connection = AcpJsonRpcConnection(
                writeLine = { line ->
                    written.add(line)
                    lines.trySend(line)
                },
                onRequest = { method, params -> turn?.onRequest(method = method, params = params) },
                onNotification = { method, params -> turn?.onNotification(method = method, params = params) }
            )
            turn = KiroCommitMessageTurn(session = KiroAcpPlanSession(connection = connection), cachedModels = cachedModels, optionsWait = optionsWait)
            val agent = launch {
                for (line in lines) {
                    val message = Json.parseToJsonElement(line).jsonObject
                    val method = message["method"]?.jsonPrimitive?.contentOrNull ?: continue
                    val id: JsonElement = message["id"] ?: continue
                    when (method) {
                        "initialize" -> {
                            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"result":$initializeResult}""")
                        }
                        "session/new" -> {
                            script.beforeNewSession.forEach { fed -> connection.onLine(line = fed) }
                            connection.onLine(line = script.newSessionAnswer(id.toString()))
                        }
                        "session/prompt" -> {
                            script.duringPrompt.forEach { fed -> connection.onLine(line = fed) }
                            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"result":{"stopReason":"end_turn"}}""")
                        }
                        else -> {
                            connection.onLine(line = """{"jsonrpc":"2.0","id":$id,"result":{}}""")
                        }
                    }
                }
            }
            val reply = runCatching { turn.run(prompt = "Write it", cwd = Path.of("/tmp/diffy-test"), clientVersion = "1.0") }
            agent.cancel()
            Outcome(reply = reply, written = written.map { line -> Json.parseToJsonElement(line).jsonObject })
        }
    }

    @Test
    fun `run - should pick Haiku from the config update and return the reply`() {
        // GIVEN
        val script = Script(
            beforeNewSession = listOf(configUpdate("auto", "claude-haiku-4.5", "claude-haiku-5.5")),
            duringPrompt = listOf(chunk(text = "Add a"), chunk(text = "\\n\\nIt adds a."))
        )

        // WHEN
        val outcome = runTurn(script = script)

        // THEN
        assertSoftly {
            outcome.reply.getOrThrow() shouldBe "Add a\n\nIt adds a."
            outcome.configValue(configId = "model") shouldBe "claude-haiku-5.5"
            outcome.configValue(configId = "mode") shouldBe "vibe"
            outcome.configValue(configId = "memoryReflection") shouldBe "off"
            outcome.configValue(configId = "autopilot") shouldBe "off"
            outcome.requests(method = "session/prompt").size shouldBe 1
        }
    }

    @Test
    fun `run - should use auto when no model list arrives in time`() {
        // WHEN
        val outcome = runTurn(script = Script(), optionsWait = 10.milliseconds)

        // THEN
        outcome.configValue(configId = "model") shouldBe "auto"
    }

    @Test
    fun `run - should prefer the cached model list`() {
        // GIVEN
        val cached = listOf(KiroCliModel(id = "claude-haiku-6.0", name = "Claude Haiku 6", description = "", effortLevels = emptyList(), defaultEffort = null))
        val script = Script(beforeNewSession = listOf(configUpdate("claude-haiku-5.5")))

        // WHEN
        val outcome = runTurn(script = script, cachedModels = cached)

        // THEN
        outcome.configValue(configId = "model") shouldBe "claude-haiku-6.0"
    }

    @Test
    fun `run - should reject a permission request from the agent`() {
        // GIVEN
        val permission = """{"jsonrpc":"2.0","id":"perm_1","method":"session/request_permission","params":{"sessionId":"sess_1",
            "options":[{"optionId":"yes","kind":"allow_once"},{"optionId":"no","kind":"reject_once"}]}}""".replace(oldValue = "\n", newValue = "")
        val script = Script(duringPrompt = listOf(permission, chunk(text = "Fix it")))

        // WHEN
        val outcome = runTurn(script = script, optionsWait = 10.milliseconds)

        // THEN
        val answer = outcome.written.single { message -> message["id"]?.jsonPrimitive?.contentOrNull == "perm_1" }
        val result = answer["result"]!!.jsonObject["outcome"]!!.jsonObject
        assertSoftly {
            result["outcome"]?.jsonPrimitive?.content shouldBe "selected"
            result["optionId"]?.jsonPrimitive?.content shouldBe "no"
            outcome.reply.getOrThrow() shouldBe "Fix it"
        }
    }

    @Test
    fun `run - should ignore chunks of another session`() {
        // GIVEN
        val script = Script(duringPrompt = listOf(chunk(text = "other", sessionId = "sess_2"), chunk(text = "mine")))

        // WHEN
        val outcome = runTurn(script = script, optionsWait = 10.milliseconds)

        // THEN
        outcome.reply.getOrThrow() shouldBe "mine"
    }

    @Test
    fun `run - should report that kiro-cli is not logged in`() {
        // GIVEN
        val script = Script(
            newSessionAnswer = { id -> """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"Authentication required"}}""" }
        )

        // WHEN
        val outcome = runTurn(script = script)

        // THEN
        assertSoftly {
            shouldThrow<KiroCliNotLoggedInException> { outcome.reply.getOrThrow() }
            outcome.requests(method = "session/prompt").size shouldBe 0
            outcome.written.map { message -> message["method"]?.jsonPrimitive?.contentOrNull } shouldContain "session/new"
        }
    }
}