package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroPullRequestDescriptionCleanerTest {
    @Test
    fun `clean - unwraps a fully fenced reply`() {
        // GIVEN
        val reply = "```markdown\nSummary\n\n- one\n```"

        // WHEN
        val cleaned = KiroPullRequestDescriptionCleaner.clean(reply = reply)

        // THEN
        cleaned shouldBe "Summary\n\n- one"
    }

    @Test
    fun `clean - drops a leading label`() {
        // GIVEN
        val reply = "**Description:**\nSummary text"

        // WHEN
        val cleaned = KiroPullRequestDescriptionCleaner.clean(reply = reply)

        // THEN
        cleaned shouldBe "Summary text"
    }

    @Test
    fun `clean - returns null for a blank reply`() {
        // GIVEN
        val reply = " \n\r\n "

        // WHEN
        val cleaned = KiroPullRequestDescriptionCleaner.clean(reply = reply)

        // THEN
        cleaned shouldBe null
    }

    @Test
    fun `clean - keeps inner fences`() {
        // GIVEN
        val reply = "Summary\n\n```kotlin\nval a = 1\n```\n\nMore"

        // WHEN
        val cleaned = KiroPullRequestDescriptionCleaner.clean(reply = reply)

        // THEN
        cleaned shouldBe reply
    }

    @Test
    fun `clean - collapses blank lines and trims trailing spaces`() {
        // GIVEN
        val reply = "One  \n\n\n\nTwo"

        // WHEN
        val cleaned = KiroPullRequestDescriptionCleaner.clean(reply = reply)

        // THEN
        cleaned shouldBe "One\n\nTwo"
    }
}