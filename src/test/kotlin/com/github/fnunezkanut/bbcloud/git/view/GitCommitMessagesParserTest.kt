package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.maps.shouldContainExactly
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitCommitMessagesParserTest {
    @Test
    fun `parse - should key full messages by hash and trim trailing newlines`() {
        // GIVEN
        val output = buildString {
            append("aaa").append(FIELD).append("Subject one\n\nBody\n").append(RECORD)
            append('\n')
            append("bbb").append(FIELD).append("Subject | two\twith tab\n").append(RECORD)
            append('\n')
        }

        // WHEN
        val messages = GitCommitMessagesParser.parse(output = output)

        // THEN
        messages shouldContainExactly mapOf(
            "aaa" to "Subject one\n\nBody",
            "bbb" to "Subject | two\twith tab"
        )
    }

    private companion object {
        val RECORD = GitViewRecordSeparators.RECORD
        val FIELD = GitViewRecordSeparators.FIELD
    }
}