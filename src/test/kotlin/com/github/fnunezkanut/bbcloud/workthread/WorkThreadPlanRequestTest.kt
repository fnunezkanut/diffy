package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class WorkThreadPlanRequestTest {
    private val request = WorkThreadPlanRequest(
        worktreePath = Path.of("/home/dev/.worktrees/my-repo--login-fix"),
        projectRoot = Path.of("/home/dev/.worktrees/my-repo--login-fix"),
        workThreadName = "login-fix",
        prompt = "Fix the login",
        modelId = "opus",
        effort = null,
        memoryReflection = null
    )

    @Test
    fun `isAutomatic and compactsFirst - should compact only before Implement turns`() {
        // GIVEN
        val plan = request
        val automaticClarify = request.copy(kind = WorkThreadTurnKind.Clarify, prompt = "")
        val clarifyAnswer = request.copy(kind = WorkThreadTurnKind.Clarify, prompt = "1a, 2b")
        val automaticImplement = request.copy(kind = WorkThreadTurnKind.Implement, prompt = "  ")
        val implementWithText = request.copy(kind = WorkThreadTurnKind.Implement, prompt = "Skip step 3")

        // WHEN
        val automatic = listOf(plan, automaticClarify, clarifyAnswer, automaticImplement, implementWithText).map { turn -> turn.isAutomatic }
        val compacts = listOf(plan, automaticClarify, clarifyAnswer, automaticImplement, implementWithText).map { turn -> turn.compactsFirst }

        // THEN
        assertSoftly {
            automatic shouldBe listOf(false, true, false, true, false)
            compacts shouldBe listOf(false, false, false, true, true)
        }
    }
}