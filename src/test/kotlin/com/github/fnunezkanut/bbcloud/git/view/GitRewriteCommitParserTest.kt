package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitRewriteCommitParserTest {
    @Test
    fun `parse - should read commits with parents trees authors and raw messages`() {
        // GIVEN
        val output = buildString {
            append("aaa").append(FIELD).append("bbb ccc").append(FIELD).append("tree1").append(FIELD)
            append("A U Thor").append(FIELD).append("a@example.com").append(FIELD).append("1700000000 +0100")
            append(FIELD).append("Subject one\n\nBody one\n").append(RECORD)
            append('\n')
            append("bbb").append(FIELD).append("ddd").append(FIELD).append("tree2").append(FIELD)
            append("Other").append(FIELD).append("o@example.com").append(FIELD).append("1700000100 +0000")
            append(FIELD).append("Subject | two\twith tab").append(RECORD)
            append('\n')
        }

        // WHEN
        val commits = GitRewriteCommitParser.parse(output = output)

        // THEN
        commits.size shouldBe 2
        commits[0].hash shouldBe "aaa"
        commits[0].parents shouldBe listOf("bbb", "ccc")
        commits[0].treeHash shouldBe "tree1"
        commits[0].authorName shouldBe "A U Thor"
        commits[0].authorEmail shouldBe "a@example.com"
        commits[0].authorDateRaw shouldBe "1700000000 +0100"
        commits[0].message shouldBe "Subject one\n\nBody one\n"
        commits[1].parents shouldBe listOf("ddd")
        commits[1].message shouldBe "Subject | two\twith tab"
    }

    @Test
    fun `parse - should read a root commit without parents`() {
        // GIVEN
        val output = listOf("root", "", "tree", "A", "a@example.com", "1 +0000", "Root")
            .joinToString(separator = FIELD.toString()) + RECORD

        // WHEN
        val commits = GitRewriteCommitParser.parse(output = output)

        // THEN
        commits.single().parents shouldBe emptyList()
    }

    private companion object {
        val RECORD = GitViewRecordSeparators.RECORD
        val FIELD = GitViewRecordSeparators.FIELD
    }
}