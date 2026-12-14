package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.isValidBranchName
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewBranchCreationTest {
    private fun ref(kind: GitRefKind, shortName: String, fullName: String, remote: String? = null): GitRefEntry {
        return GitRefEntry(
            kind = kind,
            fullName = fullName,
            shortName = shortName,
            remote = remote,
            targetHash = "c0",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun local(name: String): GitRefEntry {
        return ref(kind = GitRefKind.LOCAL, shortName = name, fullName = "refs/heads/$name")
    }

    private fun remote(remote: String, branch: String): GitRefEntry {
        return ref(
            kind = GitRefKind.REMOTE,
            shortName = "$remote/$branch",
            fullName = "refs/remotes/$remote/$branch",
            remote = remote
        )
    }

    private fun state(
        operationState: GitOperationState = GitOperationState.NONE,
        branchInfo: com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo? = testBranchInfo(),
        refs: List<GitRefEntry> = emptyList()
    ): GitViewUiState {
        return GitViewUiState(
            repository = GitViewRepository(root = Path.of("/repo")),
            operationState = operationState,
            branchInfo = branchInfo,
            refs = refs
        )
    }

    @Nested
    inner class ValidBranchName {
        @Test
        fun `isValidBranchName - should accept plain, slashed and punctuated names`() {
            // WHEN
            val results = listOf("main", "feature-x", "team/feature-x", "release/1.2", "a_b-c.d").map(::isValidBranchName)

            // THEN
            results shouldContainExactly listOf(true, true, true, true, true)
        }

        @Test
        fun `isValidBranchName - should reject blank, option-like and malformed names`() {
            // GIVEN
            val names = listOf(
                "",
                " ",
                "-feature",
                "/feature",
                "feature/",
                ".feature",
                "feature.",
                "feature..x",
                "feature//x",
                "feature@{x",
                "feature x",
                "feature~x",
                "feature^x",
                "feature:x",
                "feature?x",
                "feature*x",
                "feature[x",
                "feature\\x",
                "feature.lock",
                "feature/.hidden",
                "feature/x.lock",
                "@"
            )

            // WHEN
            val results = names.map(::isValidBranchName)

            // THEN
            results shouldContainExactly List(names.size) { false }
        }
    }

    @Nested
    inner class NameProblem {
        @Test
        fun `remoteBranchNames - should strip the remote prefix from each remote-tracking branch`() {
            // GIVEN
            val refs = listOf(
                remote(remote = "origin", branch = "feature-x"),
                remote(remote = "upstream", branch = "team/topic"),
                local(name = "main")
            )

            // WHEN
            val names = remoteBranchNames(refs = refs)

            // THEN
            names shouldContainExactly setOf("feature-x", "team/topic")
        }

        @Test
        fun `branchNameProblem - should report blank, invalid, local and remote collisions`() {
            // GIVEN
            val locals = setOf("main", "feature-x")
            val remotes = setOf("feature-x", "release")

            // WHEN
            val blank = branchNameProblem(name = " ", existingLocalNames = locals, existingRemoteBranchNames = remotes)
            val invalid = branchNameProblem(name = "bad..name", existingLocalNames = locals, existingRemoteBranchNames = remotes)
            val local = branchNameProblem(name = "main", existingLocalNames = locals, existingRemoteBranchNames = remotes)
            val remoteOnly = branchNameProblem(name = "release", existingLocalNames = locals, existingRemoteBranchNames = remotes)
            val both = branchNameProblem(name = "feature-x", existingLocalNames = locals, existingRemoteBranchNames = remotes)
            val available = branchNameProblem(name = "new-branch", existingLocalNames = locals, existingRemoteBranchNames = remotes)

            // THEN
            assertSoftly {
                blank shouldBe BranchNameProblem.BLANK
                invalid shouldBe BranchNameProblem.INVALID
                local shouldBe BranchNameProblem.ALREADY_EXISTS
                remoteOnly shouldBe BranchNameProblem.REMOTE_EXISTS
                both shouldBe BranchNameProblem.ALREADY_EXISTS
                available shouldBe null
            }
        }

        @Test
        fun `localBranchStartPoint - should use the full ref so git resolves the current tip`() {
            // GIVEN
            val branch = local(name = "team/feature-x")

            // WHEN
            val startPoint = localBranchStartPoint(ref = branch)

            // THEN
            startPoint shouldBe "refs/heads/team/feature-x"
        }
    }

    @Nested
    inner class Available {
        @Test
        fun `branchCreationAvailable - should be true for a normal repository with a HEAD commit`() {
            // WHEN
            val result = branchCreationAvailable(state = state())

            // THEN
            result shouldBe true
        }

        @Test
        fun `branchCreationAvailable - should be false in an initial repository`() {
            // GIVEN
            val initial = state(branchInfo = testBranchInfo(head = "", headHash = null, initial = true))

            // WHEN
            val result = branchCreationAvailable(state = initial)

            // THEN
            result shouldBe false
        }

        @Test
        fun `branchCreationAvailable - should be false while a git operation is in progress`() {
            // GIVEN
            val operations = GitOperationState.entries.filter { operation -> operation != GitOperationState.NONE }

            // WHEN
            val results = operations.map { operation -> branchCreationAvailable(state = state(operationState = operation)) }

            // THEN
            results shouldContainExactly List(operations.size) { false }
        }

        @Test
        fun `branchCreationAvailable - should use local refs when the status has no HEAD hash yet`() {
            // GIVEN
            val withRefs = state(branchInfo = null, refs = listOf(local(name = "main")))
            val withoutRefs = state(branchInfo = null)

            // WHEN
            val withRefsResult = branchCreationAvailable(state = withRefs)
            val withoutRefsResult = branchCreationAvailable(state = withoutRefs)

            // THEN
            assertSoftly {
                withRefsResult shouldBe true
                withoutRefsResult shouldBe false
            }
        }
    }
}