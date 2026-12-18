package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class LocalWorktreeNodeTest {
    private val root = Path.of("/nonexistent/repo")

    private fun branch(name: String, isHead: Boolean = false): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "h-$name",
            isHead = isHead,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun entry(
        path: String,
        branch: String?,
        detached: Boolean = false,
        bare: Boolean = false,
        locked: Boolean = false,
        prunable: Boolean = false
    ): WorktreeEntry {
        return WorktreeEntry(
            path = Path.of(path),
            head = "abc1234567",
            branchName = branch,
            isBare = bare,
            isDetached = detached,
            isLocked = locked,
            lockReason = null,
            isPrunable = prunable
        )
    }

    private fun tree(refs: List<GitRefEntry>, worktrees: List<WorktreeEntry>, repositoryRoot: Path = root, filter: String = ""): List<LocalWorktreeNode> {
        return localWorktreeTree(refs = refs, worktrees = worktrees, repositoryRoot = repositoryRoot, filter = filter)
    }

    private fun LocalWorktreeNode.branchNames(): List<String> {
        return branches.map { ref -> ref.shortName }
    }

    @Nested
    inner class WithoutWorktrees {
        @Test
        fun `localWorktreeTree - should show one current node with every branch when no worktree is loaded`() {
            // GIVEN
            val refs = listOf(branch("zeta"), branch("alpha", isHead = true))

            // WHEN
            val nodes = tree(refs = refs, worktrees = emptyList())

            // THEN
            nodes shouldHaveSize 1
            assertSoftly(nodes.single()) {
                location.path shouldBe root
                location.isMainWorktree shouldBe true
                isCurrent shouldBe true
                branchNames() shouldContainExactly listOf("alpha", "zeta")
            }
        }
    }

    @Nested
    inner class SingleWorktree {
        @Test
        fun `localWorktreeTree - should list the checked out branch first and the rest by name`() {
            // GIVEN
            val refs = listOf(branch("beta"), branch("main", isHead = true), branch("Alpha"))
            val worktrees = listOf(entry(path = "/nonexistent/repo", branch = "main"))

            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees)

            // THEN
            nodes.single().branchNames() shouldContainExactly listOf("main", "Alpha", "beta")
        }
    }

    @Nested
    inner class LinkedWorktrees {
        private val refs = listOf(branch("main", isHead = true), branch("feature-b"), branch("feature-a"), branch("spare"))
        private val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/wt-z", branch = "feature-b"),
            entry(path = "/nonexistent/wt-a", branch = "feature-a")
        )

        @Test
        fun `localWorktreeTree - should order main first then the others by folder name`() {
            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees)

            // THEN
            assertSoftly {
                nodes.map { node -> node.folderName } shouldContainExactly listOf("repo", "wt-a", "wt-z")
                nodes[0].isCurrent shouldBe true
                nodes[1].isCurrent shouldBe false
            }
        }

        @Test
        fun `localWorktreeTree - should keep each linked branch under its worktree and the spare ones under main`() {
            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees)

            // THEN
            assertSoftly {
                nodes[0].branchNames() shouldContainExactly listOf("main", "spare")
                nodes[1].branchNames() shouldContainExactly listOf("feature-a")
                nodes[2].branchNames() shouldContainExactly listOf("feature-b")
            }
        }

        @Test
        fun `localWorktreeTree - should put the current linked worktree right after main`() {
            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees, repositoryRoot = Path.of("/nonexistent/wt-z"))

            // THEN
            assertSoftly {
                nodes.map { node -> node.folderName } shouldContainExactly listOf("repo", "wt-z", "wt-a")
                nodes.map { node -> node.isCurrent } shouldContainExactly listOf(false, true, false)
            }
        }
    }

    @Nested
    inner class WorktreeFlags {
        @Test
        fun `localWorktreeTree - should keep the hash of a detached worktree and no branch rows`() {
            // GIVEN
            val worktrees = listOf(entry(path = "/nonexistent/repo", branch = "main"), entry(path = "/nonexistent/wt", branch = null, detached = true))

            // WHEN
            val nodes = tree(refs = listOf(branch("main")), worktrees = worktrees)

            // THEN
            assertSoftly(nodes[1]) {
                detachedHash shouldBe "abc1234567"
                branches.shouldBeEmpty()
            }
        }

        @Test
        fun `localWorktreeTree - should report missing and git locked worktrees`() {
            // GIVEN
            val worktrees = listOf(
                entry(path = "/nonexistent/repo", branch = "main"),
                entry(path = "/nonexistent/gone", branch = "gone", prunable = true),
                entry(path = "/nonexistent/held", branch = "held", locked = true)
            )

            // WHEN
            val nodes = tree(refs = listOf(branch("main"), branch("gone"), branch("held")), worktrees = worktrees)

            // THEN
            assertSoftly {
                nodes.single { node -> node.folderName == "gone" }.location.isMissing shouldBe true
                nodes.single { node -> node.folderName == "held" }.location.isGitLocked shouldBe true
                nodes.single { node -> node.folderName == "repo" }.location.isMissing shouldBe false
            }
        }

        @Test
        fun `localWorktreeTree - should read the pull request id from a work tree folder`() {
            // GIVEN
            val worktrees = listOf(entry(path = "/nonexistent/repo", branch = "main"), entry(path = "/nonexistent/repo--pr-7", branch = "pr-seven"))

            // WHEN
            val nodes = tree(refs = listOf(branch("main"), branch("pr-seven")), worktrees = worktrees)

            // THEN
            assertSoftly {
                nodes[0].location.pullRequestId.shouldBeNull()
                nodes[1].location.pullRequestId shouldBe 7L
            }
        }

        @Test
        fun `localWorktreeTree - should list a branch under both worktrees when two have it checked out`() {
            // GIVEN
            val worktrees = listOf(entry(path = "/nonexistent/repo", branch = "main"), entry(path = "/nonexistent/copy", branch = "main"))

            // WHEN
            val nodes = tree(refs = listOf(branch("main")), worktrees = worktrees)

            // THEN
            nodes.map { node -> node.branchNames() } shouldContainExactly listOf(listOf("main"), listOf("main"))
        }

        @Test
        fun `localWorktreeTree - should hold the spare branches in a bare main worktree`() {
            // GIVEN
            val worktrees = listOf(entry(path = "/nonexistent/repo.git", branch = "main", bare = true), entry(path = "/nonexistent/wt", branch = "feature"))

            // WHEN
            val nodes = tree(refs = listOf(branch("main"), branch("feature")), worktrees = worktrees)

            // THEN
            assertSoftly {
                nodes[0].isBare shouldBe true
                nodes[0].branchNames() shouldContainExactly listOf("main")
                nodes[1].branchNames() shouldContainExactly listOf("feature")
            }
        }
    }

    @Nested
    inner class RowLabel {
        @Test
        fun `worktreeRowLabel - should show PR number for a PR work tree and the folder name otherwise`() {
            // GIVEN
            val worktrees = listOf(
                entry(path = "/nonexistent/repo", branch = "main"),
                entry(path = "/nonexistent/repo--pr-42", branch = "feature")
            )

            // WHEN
            val nodes = tree(refs = listOf(branch("main"), branch("feature")), worktrees = worktrees)

            // THEN
            nodes.map { node -> worktreeRowLabel(node = node) } shouldContainExactly listOf("repo", "PR #42")
        }
    }

    @Nested
    inner class DisplayPath {
        @Test
        fun `worktreeDisplayPath - should shorten only whole segments under the user home`() {
            // WHEN / THEN
            assertSoftly {
                worktreeDisplayPath(Path.of("/Users/me/Projects/app"), Path.of("/Users/me")) shouldBe "~/Projects/app"
                worktreeDisplayPath(Path.of("/Users/me"), Path.of("/Users/me")) shouldBe "~"
                worktreeDisplayPath(Path.of("/opt/app"), Path.of("/Users/me")) shouldBe "/opt/app"
                worktreeDisplayPath(Path.of("/Users/me-other/app"), Path.of("/Users/me")) shouldBe "/Users/me-other/app"
                worktreeDisplayPath(Path.of("/Users/me/app"), Path.of("/Users/me/")) shouldBe "~/app"
            }
        }
    }

    @Nested
    inner class Filtering {
        private val refs = listOf(branch("main"), branch("Feature-X"), branch("other"))
        private val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/wt", branch = "Feature-X"),
            entry(path = "/nonexistent/detached", branch = null, detached = true)
        )

        @Test
        fun `localWorktreeTree - should drop branches that do not match ignoring case`() {
            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees, filter = " feature ")

            // THEN
            nodes.map { node -> node.folderName to node.branchNames() } shouldContainExactly listOf("wt" to listOf("Feature-X"))
        }

        @Test
        fun `localWorktreeTree - should hide nodes with no match and the detached rows`() {
            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees, filter = "other")

            // THEN
            nodes.map { node -> node.folderName } shouldContainExactly listOf("repo")
        }

        @Test
        fun `localWorktreeTree - should keep detached rows when the filter is blank`() {
            // WHEN
            val nodes = tree(refs = refs, worktrees = worktrees, filter = "  ")

            // THEN
            nodes.single { node -> node.folderName == "detached" }.detachedHash shouldBe "abc1234567"
        }
    }
}