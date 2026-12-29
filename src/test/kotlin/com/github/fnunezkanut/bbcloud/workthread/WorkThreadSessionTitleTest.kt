package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.KiroSessionSummary
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class WorkThreadSessionTitleTest {
    private val name = "JIRA-123_test"

    private fun session(id: String, title: String, updatedAt: String = "2026-12-27T20:00:00.000Z"): KiroSessionSummary {
        return KiroSessionSummary(sessionId = id, cwd = "/home/dev/.worktrees/my-repo--JIRA-123_test", title = title, updatedAt = updatedAt)
    }

    @Test
    fun `title - should number every title after the first`() {
        // WHEN / THEN
        assertSoftly {
            WorkThreadSessionTitle.title(workThreadName = name, number = 1) shouldBe "JIRA-123_test.plan"
            WorkThreadSessionTitle.title(workThreadName = name, number = 2) shouldBe "JIRA-123_test.plan (2)"
        }
    }

    @Test
    fun `numberOf - should read only this work thread's plan titles`() {
        // GIVEN
        val titles = listOf(
            "JIRA-123_test.plan",
            "JIRA-123_test.plan (3)",
            "JIRA-123_test.plan (x)",
            "JIRA-123_test.plan (1)",
            "JIRA-123_test.plans",
            "JIRA-1234_test.plan",
            "New Session"
        )

        // WHEN
        val numbers = titles.map { title -> WorkThreadSessionTitle.numberOf(title = title, workThreadName = name) }

        // THEN
        numbers shouldBe listOf(1, 3, null, null, null, null, null)
    }

    @Test
    fun `nextTitle - should follow the highest numbered plan title`() {
        // WHEN / THEN
        assertSoftly {
            WorkThreadSessionTitle.nextTitle(existingTitles = emptyList(), workThreadName = name) shouldBe "JIRA-123_test.plan"
            WorkThreadSessionTitle.nextTitle(existingTitles = listOf("JIRA-123_test.plan"), workThreadName = name) shouldBe "JIRA-123_test.plan (2)"
            WorkThreadSessionTitle.nextTitle(
                existingTitles = listOf("JIRA-123_test.plan", "JIRA-123_test.plan (3)"),
                workThreadName = name
            ) shouldBe "JIRA-123_test.plan (4)"
            WorkThreadSessionTitle.nextTitle(existingTitles = listOf("JIRA-1234_test.plan", "New Session"), workThreadName = name) shouldBe
                "JIRA-123_test.plan"
        }
    }

    @Test
    fun `latestPlanSession - should pick the highest numbered title and the newest on a tie`() {
        // GIVEN
        val sessions = listOf(
            session(id = "s1", title = "JIRA-123_test.plan"),
            session(id = "s3", title = "JIRA-123_test.plan (3)", updatedAt = "2026-12-27T19:00:00.000Z"),
            session(id = "s3b", title = "JIRA-123_test.plan (3)", updatedAt = "2026-12-27T21:00:00.000Z"),
            session(id = "s2", title = "JIRA-123_test.plan (2)"),
            session(id = "other", title = "JIRA-1234_test.plan (9)")
        )

        // WHEN
        val latest = WorkThreadSessionTitle.latestPlanSession(sessions = sessions, workThreadName = name)

        // THEN
        latest shouldBe "s3b"
    }

    @Test
    fun `latestPlanSession - should return null without a plan title`() {
        // GIVEN
        val sessions = listOf(session(id = "s1", title = "New Session"))

        // WHEN
        val latest = WorkThreadSessionTitle.latestPlanSession(sessions = sessions, workThreadName = name)

        // THEN
        latest.shouldBeNull()
    }
}