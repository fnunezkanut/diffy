package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCommitMessageCleanerTest {
    private val message = "Add the commit message button\n\nIt asks Kiro for a message. The reply replaces the text."

    @Test
    fun `clean - should keep a normal two-paragraph message unchanged`() {
        KiroCommitMessageCleaner.clean(reply = message) shouldBe message
    }

    @Test
    fun `clean - should remove a code fence with a language tag`() {
        KiroCommitMessageCleaner.clean(reply = "```text\n$message\n```") shouldBe message
    }

    @Test
    fun `clean - should remove wrapping quotes and backticks`() {
        assertSoftly {
            KiroCommitMessageCleaner.clean(reply = "\"$message\"") shouldBe message
            KiroCommitMessageCleaner.clean(reply = "`Fix the build`") shouldBe "Fix the build"
        }
    }

    @Test
    fun `clean - should drop a commit message label`() {
        assertSoftly {
            KiroCommitMessageCleaner.clean(reply = "Commit message:\n$message") shouldBe message
            KiroCommitMessageCleaner.clean(reply = "**Commit message:** Fix the build") shouldBe "Fix the build"
        }
    }

    @Test
    fun `clean - should normalize line endings, trailing spaces and extra blank lines`() {
        // GIVEN
        val reply = "Add the button  \r\n\r\n\r\n\r\nIt asks Kiro.\r\n"

        // WHEN
        val cleaned = KiroCommitMessageCleaner.clean(reply = reply)

        // THEN
        cleaned shouldBe "Add the button\n\nIt asks Kiro."
    }

    @Test
    fun `clean - should return null for a blank reply`() {
        assertSoftly {
            KiroCommitMessageCleaner.clean(reply = "  \n ").shouldBeNull()
            KiroCommitMessageCleaner.clean(reply = "```\n```").shouldBeNull()
        }
    }
}