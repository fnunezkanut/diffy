package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class DiffyGitViewPendingOpensTest {
    @Test
    fun `consume - should return true once and then false`() {
        // GIVEN a marked work tree
        val pendingOpens = DiffyGitViewPendingOpens()
        pendingOpens.add(worktreePath = Path.of("/tmp/.worktrees/clone--feature-x"))

        // WHEN it is consumed twice
        val first = pendingOpens.consume(projectBasePath = Path.of("/tmp/.worktrees/clone--feature-x"))
        val second = pendingOpens.consume(projectBasePath = Path.of("/tmp/.worktrees/clone--feature-x"))

        // THEN
        assertSoftly {
            first shouldBe true
            second shouldBe false
        }
    }

    @Test
    fun `consume - should return false for a path that was never marked`() {
        // GIVEN
        val pendingOpens = DiffyGitViewPendingOpens()

        // WHEN
        val result = pendingOpens.consume(projectBasePath = Path.of("/tmp/.worktrees/clone--other"))

        // THEN
        result shouldBe false
    }

    @Test
    fun `consume - should match paths after normalization`() {
        // GIVEN a path with a relative segment
        val pendingOpens = DiffyGitViewPendingOpens()
        pendingOpens.add(worktreePath = Path.of("/tmp/work/../.worktrees/clone--feature-x"))

        // WHEN the normalized form is consumed
        val result = pendingOpens.consume(projectBasePath = Path.of("/tmp/.worktrees/clone--feature-x"))

        // THEN
        result shouldBe true
    }
}