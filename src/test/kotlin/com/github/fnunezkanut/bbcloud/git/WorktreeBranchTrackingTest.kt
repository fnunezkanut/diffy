package com.github.fnunezkanut.bbcloud.git

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class WorktreeBranchTrackingTest {
    @Test
    fun `fetchRefspec - should force-fetch the branch into its remote-tracking ref`() {
        // GIVEN
        val branch = "FLEX-830-otel"

        // WHEN
        val result = WorktreeBranchTracking.fetchRefspec(remoteName = "origin", branch = branch)

        // THEN
        result shouldBe "+refs/heads/FLEX-830-otel:refs/remotes/origin/FLEX-830-otel"
    }

    @Test
    fun `remoteTrackingRef - should keep slashes in the branch name`() {
        // GIVEN
        val branch = "feature/nested/name"

        // WHEN
        val result = WorktreeBranchTracking.remoteTrackingRef(remoteName = "origin", branch = branch)

        // THEN
        result shouldBe "refs/remotes/origin/feature/nested/name"
    }

    @Test
    fun `needsUpstream - should be true when the branch has no upstream`() {
        // GIVEN only the command-line echo and no upstream line
        val output = "$ git for-each-ref --format=%(upstream) refs/heads/feature\n"

        // WHEN
        val result = WorktreeBranchTracking.needsUpstream(upstreamOutput = output)

        // THEN
        result shouldBe true
    }

    @Test
    fun `needsUpstream - should be false when an upstream is configured`() {
        // GIVEN
        val output = "$ git for-each-ref --format=%(upstream) refs/heads/feature\nrefs/remotes/origin/feature"

        // WHEN
        val result = WorktreeBranchTracking.needsUpstream(upstreamOutput = output)

        // THEN
        result shouldBe false
    }

    @Test
    fun `needsUpstream - should be false when the upstream could not be read`() {
        // GIVEN
        val output: String? = null

        // WHEN
        val result = WorktreeBranchTracking.needsUpstream(upstreamOutput = output)

        // THEN
        result shouldBe false
    }
}