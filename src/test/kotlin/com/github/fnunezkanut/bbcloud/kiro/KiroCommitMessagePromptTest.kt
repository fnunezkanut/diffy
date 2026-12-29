package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCommitMessagePromptTest {
    private val template = "files:{{STAGED_FILES}}|diff{{TRUNCATED_NOTE}}:{{STAGED_DIFF}}"

    @Test
    fun `build - should fill the placeholders`() {
        // GIVEN
        val files = "M\ta.txt\n"
        val diff = "diff --git a/a.txt b/a.txt\n"

        // WHEN
        val prompt = KiroCommitMessagePrompt.build(files = files, diff = diff, diffTruncated = false, template = template)

        // THEN
        prompt shouldBe "files:M\ta.txt|diff:diff --git a/a.txt b/a.txt"
    }

    @Test
    fun `build - should add the truncated note only when the diff was cut`() {
        // WHEN
        val prompt = KiroCommitMessagePrompt.build(files = "M\ta", diff = "d", diffTruncated = true, template = template)

        // THEN
        prompt shouldBe "files:M\ta|diff (cut to its first part; the file list is complete):d"
    }

    @Test
    fun `build - should not expand placeholders inside the diff`() {
        // WHEN
        val prompt = KiroCommitMessagePrompt.build(files = "M\ta", diff = "+{{STAGED_FILES}} {{STAGED_DIFF}}", diffTruncated = false, template = template)

        // THEN
        prompt shouldBe "files:M\ta|diff:+{{STAGED_FILES}} {{STAGED_DIFF}}"
    }

    @Test
    fun `build - should load the shipped instructions`() {
        // WHEN
        val prompt = KiroCommitMessagePrompt.build(files = "M\ta.txt", diff = "diff --git a/a.txt b/a.txt", diffTruncated = false)

        // THEN
        assertSoftly {
            prompt shouldContain "Write a git commit message"
            prompt shouldContain "M\ta.txt"
            prompt shouldContain "diff --git a/a.txt b/a.txt"
            prompt shouldNotContain "{{"
        }
    }

    @Test
    fun `instructions resource - should contain every placeholder`() {
        // WHEN
        val text = KiroCommitMessagePromptTest::class.java.getResourceAsStream("/kiro/commitMessageInstructions.md")!!
            .use { input -> input.readBytes().toString(Charsets.UTF_8) }

        // THEN
        assertSoftly {
            text shouldContain "{{STAGED_FILES}}"
            text shouldContain "{{STAGED_DIFF}}"
            text shouldContain "{{TRUNCATED_NOTE}}"
        }
    }
}