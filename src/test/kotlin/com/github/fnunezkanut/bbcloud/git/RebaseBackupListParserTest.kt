package com.github.fnunezkanut.bbcloud.git

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class RebaseBackupListParserTest {
    private val head1 = "refs/diffy/backups/pr-7/100"
    private val head2 = "refs/diffy/backups/pr-7/200"
    private val head8 = "refs/diffy/backups/pr-8/150"
    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)
    private val hashC = "c".repeat(40)

    private fun line(ref: String, hash: String): String {
        return "$ref\u0000$hash"
    }

    @Test
    fun `parse - should pair head and wip refs into one snapshot`() {
        // GIVEN
        val output = listOf(line(ref = head1, hash = hashA), line(ref = "$head1-wip", hash = hashB)).joinToString("\n")

        // WHEN
        val backups = RebaseBackupListParser.parse(output = output)

        // THEN
        backups shouldContainExactly listOf(
            RebaseBackupEntry(
                pullRequestId = 7,
                createdAt = Instant.fromEpochMilliseconds(100),
                headRef = head1,
                headHash = hashA,
                wipRef = "$head1-wip",
                wipHash = hashB
            )
        )
    }

    @Test
    fun `parse - should keep a head without a wip`() {
        // WHEN
        val backups = RebaseBackupListParser.parse(output = line(ref = head1, hash = hashA))

        // THEN
        assertSoftly {
            backups shouldContainExactly listOf(
                RebaseBackupEntry(
                    pullRequestId = 7,
                    createdAt = Instant.fromEpochMilliseconds(100),
                    headRef = head1,
                    headHash = hashA,
                    wipRef = null,
                    wipHash = null
                )
            )
        }
    }

    @Test
    fun `parse - should drop a wip whose head is missing`() {
        // WHEN
        val backups = RebaseBackupListParser.parse(output = line(ref = "$head1-wip", hash = hashA))

        // THEN
        backups.map { it.headRef } shouldContainExactly emptyList()
    }

    @Test
    fun `parse - should ignore foreign refs, bad hashes and blank lines`() {
        // GIVEN
        val output = listOf(
            "",
            line(ref = "refs/heads/main", hash = hashA),
            line(ref = head1, hash = "not-a-hash"),
            line(ref = "refs/diffy/backups/pr-0/1", hash = hashA),
            "no-separator-here"
        ).joinToString("\n")

        // WHEN
        val backups = RebaseBackupListParser.parse(output = output)

        // THEN
        backups shouldContainExactly emptyList()
    }

    @Test
    fun `parse - should sort newest first and then by pull request`() {
        // GIVEN
        val output = listOf(
            line(ref = head1, hash = hashA),
            line(ref = head8, hash = hashB),
            line(ref = head2, hash = hashC)
        ).joinToString("\n")

        // WHEN
        val backups = RebaseBackupListParser.parse(output = output)

        // THEN
        assertSoftly {
            backups.map { it.headRef } shouldContainExactly listOf(head2, head8, head1)
            backups.map { it.headHash } shouldContainExactly listOf(hashC, hashB, hashA)
            backups.map { it.pullRequestId } shouldContainExactlyInAnyOrder listOf(7L, 8L, 7L)
        }
    }

    @Test
    fun `parse - should accept a SHA-256 object id`() {
        // GIVEN
        val hash = "d".repeat(64)

        // WHEN
        val backups = RebaseBackupListParser.parse(output = line(ref = head1, hash = hash))

        // THEN
        backups.single().headHash shouldBe hash
    }
}