package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitCommitMessageTest {
    @Test
    fun `splitCommitMessage - should treat a single line as the subject`() {
        // WHEN
        val parts = splitCommitMessage(message = "wip")

        // THEN
        parts shouldBe CommitMessageParts(subject = "wip", body = "")
    }

    @Test
    fun `splitCommitMessage - should split subject and body at the first blank line`() {
        // WHEN
        val parts = splitCommitMessage(message = "Add view\n\nFirst line\nSecond line")

        // THEN
        parts shouldBe CommitMessageParts(subject = "Add view", body = "First line\nSecond line")
    }

    @Test
    fun `splitCommitMessage - should join a multi-line first paragraph with single spaces`() {
        // WHEN
        val parts = splitCommitMessage(message = "Add the\nview\n\nbody")

        // THEN
        parts shouldBe CommitMessageParts(subject = "Add the view", body = "body")
    }

    @Test
    fun `splitCommitMessage - should drop runs of blank lines around the body`() {
        // WHEN
        val parts = splitCommitMessage(message = "\n\nSubject\n\n\n\nBody\n\n\n")

        // THEN
        parts shouldBe CommitMessageParts(subject = "Subject", body = "Body")
    }

    @Test
    fun `splitCommitMessage - should normalize CRLF line endings`() {
        // WHEN
        val parts = splitCommitMessage(message = "Subject\r\n\r\nBody\r\nMore")

        // THEN
        parts shouldBe CommitMessageParts(subject = "Subject", body = "Body\nMore")
    }

    @Test
    fun `splitCommitMessage - should return empty parts for an empty or blank message`() {
        // WHEN / THEN
        splitCommitMessage(message = "") shouldBe CommitMessageParts(subject = "", body = "")
        splitCommitMessage(message = "  \n \n") shouldBe CommitMessageParts(subject = "", body = "")
    }
}