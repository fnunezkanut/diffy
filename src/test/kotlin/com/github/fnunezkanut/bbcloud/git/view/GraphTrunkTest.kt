package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GraphTrunkTest {
    private fun ref(kind: GitRefKind, shortName: String, remote: String? = null): GitRefEntry {
        val prefix = when (kind) {
            GitRefKind.LOCAL -> "refs/heads/"
            GitRefKind.REMOTE -> "refs/remotes/"
            GitRefKind.TAG -> "refs/tags/"
        }
        return GitRefEntry(
            kind = kind,
            fullName = prefix + shortName,
            shortName = shortName,
            remote = remote,
            targetHash = "h",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    @Test
    fun `trunkRefs - keeps main and master branches only`() {
        // GIVEN
        val refs = listOf(
            ref(kind = GitRefKind.LOCAL, shortName = "main"),
            ref(kind = GitRefKind.LOCAL, shortName = "master"),
            ref(kind = GitRefKind.REMOTE, shortName = "origin/main", remote = "origin"),
            ref(kind = GitRefKind.REMOTE, shortName = "upstream/master", remote = "upstream"),
            ref(kind = GitRefKind.LOCAL, shortName = "feature/main"),
            ref(kind = GitRefKind.REMOTE, shortName = "origin/feature/main", remote = "origin"),
            ref(kind = GitRefKind.REMOTE, shortName = "origin/HEAD", remote = "origin"),
            ref(kind = GitRefKind.TAG, shortName = "main"),
            ref(kind = GitRefKind.REMOTE, shortName = "origin/main", remote = null)
        )

        // WHEN
        val result = GraphTrunk.trunkRefs(refs = refs).map { entry -> entry.fullName }

        // THEN
        result shouldBe listOf("refs/heads/main", "refs/heads/master", "refs/remotes/origin/main", "refs/remotes/upstream/master")
    }

    @Test
    fun `isKnown and contains - follow the two hash sets`() {
        // GIVEN
        val tipsOnly = GraphTrunk(tipHashes = setOf("t"), historyHashes = emptySet())
        val historyOnly = GraphTrunk(tipHashes = emptySet(), historyHashes = setOf("h"))

        // THEN
        assertSoftly {
            GraphTrunk.NONE.isKnown shouldBe false
            tipsOnly.isKnown shouldBe true
            historyOnly.isKnown shouldBe true
            tipsOnly.contains(hash = "t") shouldBe true
            tipsOnly.contains(hash = "h") shouldBe false
            historyOnly.contains(hash = "h") shouldBe true
            GraphTrunk.NONE.contains(hash = "t") shouldBe false
        }
    }
}