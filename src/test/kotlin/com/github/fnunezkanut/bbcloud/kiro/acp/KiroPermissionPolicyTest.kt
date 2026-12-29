package com.github.fnunezkanut.bbcloud.kiro.acp

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class KiroPermissionPolicyTest {
    private val planFile = Path.of("/repo/.agents/plans/login.plan.md")

    private val approvalOptions = """[{"optionId":"accept","name":"Accept changes","kind":"allow_once"},
        {"optionId":"reject","name":"Reject changes","kind":"reject_once"}]"""

    private fun turnApproval(vararg paths: String): JsonObject {
        val files = paths.joinToString(separator = ",") { path -> """{"path":"$path"}""" }
        return Json.parseToJsonElement(
            """{"sessionId":"s","toolCall":{"toolCallId":"t","title":"Review changes"},"options":$approvalOptions,
            "_meta":{"kiro":{"type":"turn_approval","files":[$files]}}}"""
        ).jsonObject
    }

    @Test
    fun `decide - should accept a turn that changed only the plan file`() {
        // GIVEN
        val params = turnApproval("/repo/.agents/plans/../plans/login.plan.md")

        // WHEN
        val decision = KiroPermissionPolicy.decide(params = params, allowedFile = planFile)

        // THEN
        decision shouldBe KiroPermissionDecision(optionId = "accept", rejectedPaths = emptyList())
    }

    @Test
    fun `decide - should reject a turn that changed other files and name them`() {
        // GIVEN
        val params = turnApproval("/repo/.agents/plans/login.plan.md", "/repo/src/Main.kt")

        // WHEN
        val decision = KiroPermissionPolicy.decide(params = params, allowedFile = planFile)

        // THEN
        decision shouldBe KiroPermissionDecision(optionId = "reject", rejectedPaths = listOf("/repo/src/Main.kt"))
    }

    @Test
    fun `decide - should allow other permission requests such as shell commands`() {
        // GIVEN
        val params = Json.parseToJsonElement(
            """{"sessionId":"s","toolCall":{"toolCallId":"t","title":"Run"},
            "options":[{"optionId":"no","kind":"reject_once"},{"optionId":"always","kind":"allow_always"}]}"""
        ).jsonObject

        // WHEN
        val decision = KiroPermissionPolicy.decide(params = params, allowedFile = planFile)

        // THEN
        decision shouldBe KiroPermissionDecision(optionId = "always", rejectedPaths = emptyList())
    }

    @Test
    fun `decide - should have no option when the request offers none, and rejectAll should reject`() {
        // GIVEN
        val noOptions = Json.parseToJsonElement("""{"sessionId":"s","options":[]}""").jsonObject

        // WHEN
        val none = KiroPermissionPolicy.decide(params = noOptions, allowedFile = planFile)
        val rejected = KiroPermissionPolicy.rejectAll(params = turnApproval("/repo/.agents/plans/login.plan.md"))

        // THEN
        none.optionId shouldBe null
        rejected.optionId shouldBe "reject"
    }

    @Test
    fun `acceptAll - should accept a turn that changed source files, which decide rejects`() {
        // GIVEN
        val params = turnApproval("/repo/.agents/plans/login.plan.md", "/repo/src/Main.kt")

        // WHEN
        val accepted = KiroPermissionPolicy.acceptAll(params = params)
        val decided = KiroPermissionPolicy.decide(params = params, allowedFile = planFile)

        // THEN
        accepted shouldBe KiroPermissionDecision(optionId = "accept", rejectedPaths = emptyList())
        decided.optionId shouldBe "reject"
    }

    @Test
    fun `toAcpResult - should select the option or cancel without one`() {
        // GIVEN
        val selected = KiroPermissionDecision(optionId = "no", rejectedPaths = emptyList())
        val cancelled = KiroPermissionDecision(optionId = null, rejectedPaths = emptyList())

        // WHEN
        val selectedJson = selected.toAcpResult().toString()
        val cancelledJson = cancelled.toAcpResult().toString()

        // THEN
        assertSoftly {
            selectedJson shouldBe """{"outcome":{"outcome":"selected","optionId":"no"}}"""
            cancelledJson shouldBe """{"outcome":{"outcome":"cancelled"}}"""
        }
    }
}