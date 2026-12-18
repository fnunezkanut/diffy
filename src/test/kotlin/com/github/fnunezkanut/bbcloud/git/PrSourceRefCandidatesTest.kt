package com.github.fnunezkanut.bbcloud.git

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PrSourceRefCandidatesTest {
    @Test
    fun `forWorktree - should return no candidates for the legacy naming`() {
        // WHEN
        val candidates = PrSourceRefCandidates.forWorktree(
            localSource = "feature/PROJ-482_fix",
            sourceBranch = "feature/PROJ-482_fix",
            remoteName = "origin"
        )

        // THEN
        candidates.shouldBeEmpty()
    }

    @Test
    fun `forWorktree - should return the alias then the remote-tracking ref for a separate local branch`() {
        // WHEN
        val candidates = PrSourceRefCandidates.forWorktree(
            localSource = "diffy/pr9__feature_PROJ-482_fix",
            sourceBranch = "feature/PROJ-482_fix",
            remoteName = "origin"
        )

        // THEN
        candidates shouldBe listOf("diffy/pr9__feature_PROJ-482_fix", "origin/feature/PROJ-482_fix")
    }

    @Test
    fun `forWorktree - should not repeat the remote-tracking ref`() {
        // WHEN
        val candidates = PrSourceRefCandidates.forWorktree(
            localSource = "origin/feature/PROJ-482_fix",
            sourceBranch = "feature/PROJ-482_fix",
            remoteName = "origin"
        )

        // THEN
        candidates shouldBe listOf("origin/feature/PROJ-482_fix")
    }
}