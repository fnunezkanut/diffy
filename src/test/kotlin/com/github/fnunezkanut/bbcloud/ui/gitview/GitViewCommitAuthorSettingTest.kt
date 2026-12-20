package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewCommitAuthorSettingTest {
    @Test
    fun `commitAuthorProblem - should report a blank name first`() {
        // GIVEN
        val name = "  "
        val email = ""

        // WHEN
        val problem = commitAuthorProblem(name = name, email = email)

        // THEN
        problem shouldBe CommitAuthorProblem.NAME_BLANK
    }

    @Test
    fun `commitAuthorProblem - should report a blank email`() {
        // GIVEN
        val name = "Jane Doe"
        val email = "  "

        // WHEN
        val problem = commitAuthorProblem(name = name, email = email)

        // THEN
        problem shouldBe CommitAuthorProblem.EMAIL_BLANK
    }

    @Test
    fun `commitAuthorProblem - should reject line breaks`() {
        // GIVEN
        val name = "Jane\nDoe"
        val email = "jane@example.com"

        // WHEN
        val problem = commitAuthorProblem(name = name, email = email)

        // THEN
        problem shouldBe CommitAuthorProblem.LINE_BREAK
    }

    @Test
    fun `commitAuthorProblem - should require an at sign in the email`() {
        // GIVEN
        val name = "Jane Doe"
        val email = "jane.example.com"

        // WHEN
        val problem = commitAuthorProblem(name = name, email = email)

        // THEN
        problem shouldBe CommitAuthorProblem.EMAIL_INVALID
    }

    @Test
    fun `commitAuthorProblem - should accept trimmed values`() {
        // GIVEN
        val name = " Jane Doe "
        val email = " jane@example.com "

        // WHEN
        val problem = commitAuthorProblem(name = name, email = email)

        // THEN
        problem shouldBe null
    }

    @Test
    fun `commitAuthorProblem - should accept a name that starts with a dash`() {
        // GIVEN
        val name = "-Jane Doe"
        val email = "jane@example.com"

        // WHEN
        val problem = commitAuthorProblem(name = name, email = email)

        // THEN
        problem shouldBe null
    }
}