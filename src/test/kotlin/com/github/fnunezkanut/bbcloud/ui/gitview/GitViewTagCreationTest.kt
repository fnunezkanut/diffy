package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.isValidTagName
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewTagCreationTest {
    private val commitHash = "0123456789abcdef0123456789abcdef01234567"

    private fun ref(kind: GitRefKind, shortName: String, fullName: String, targetHash: String = commitHash): GitRefEntry {
        return GitRefEntry(
            kind = kind,
            fullName = fullName,
            shortName = shortName,
            remote = null,
            targetHash = targetHash,
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun state(operationState: GitOperationState = GitOperationState.NONE, tagCreationInProgress: Boolean = false): GitViewUiState {
        return GitViewUiState(
            repository = GitViewRepository(root = Path.of("/repo")),
            operationState = operationState,
            tagCreationInProgress = tagCreationInProgress
        )
    }

    @Nested
    inner class TagName {
        @Test
        fun `isValidTagName - should accept common and slashed tag names`() {
            // WHEN
            val results = listOf("@", "v1.0.0", "release/1.2", "a_b-c.d").map(::isValidTagName)

            // THEN
            results shouldContainExactly listOf(true, true, true, true)
        }

        @Test
        fun `isValidTagName - should reject blank option-like and malformed names`() {
            // GIVEN
            val names = listOf("", " ", "-v1", "/v1", "v1/", ".v1", "v1.", "v1..x", "v1//x", "v1@{x", "v1 x", "v1~x", "v1.lock")

            // WHEN
            val results = names.map(::isValidTagName)

            // THEN
            results shouldContainExactly List(names.size) { false }
        }

        @Test
        fun `tagNameProblem - should report blank invalid and existing names`() {
            // GIVEN
            val existing = setOf("v1.0.0", "release/1.2")

            // WHEN
            val blank = tagNameProblem(name = " ", existingTagNames = existing)
            val invalid = tagNameProblem(name = "bad..name", existingTagNames = existing)
            val duplicate = tagNameProblem(name = "v1.0.0", existingTagNames = existing)
            val available = tagNameProblem(name = "v2.0.0", existingTagNames = existing)

            // THEN
            assertSoftly {
                blank shouldBe TagNameProblem.BLANK
                invalid shouldBe TagNameProblem.INVALID
                duplicate shouldBe TagNameProblem.ALREADY_EXISTS
                available shouldBe null
            }
        }
    }

    @Nested
    inner class Targets {
        @Test
        fun `commitTagTarget - should capture the full commit identity`() {
            // GIVEN
            val commit = testCommit(hash = commitHash).copy(subject = "Add tag support")

            // WHEN
            val target = commitTagTarget(commit = commit)

            // THEN
            assertSoftly {
                target.kind shouldBe GitTagTargetKind.COMMIT
                target.commitHash shouldBe commitHash
                target.label shouldBe commit.shortHash
                target.shortHash shouldBe commit.shortHash
                target.subject shouldBe "Add tag support"
            }
        }

        @Test
        fun `branchTagTarget - should retain the selected hash when the branch later moves`() {
            // GIVEN
            val original = ref(kind = GitRefKind.LOCAL, shortName = "main", fullName = "refs/heads/main")
            val commit = testCommit(hash = commitHash).copy(subject = "Release commit")

            // WHEN
            val target = branchTagTarget(ref = original, commits = listOf(commit))
            val movedHash = "fedcba9876543210fedcba9876543210fedcba98"
            val moved = original.copy(targetHash = movedHash)

            // THEN
            assertSoftly {
                moved.targetHash shouldBe movedHash
                target.kind shouldBe GitTagTargetKind.LOCAL_BRANCH
                target.commitHash shouldBe commitHash
                target.label shouldBe "main"
                target.shortHash shouldBe commit.shortHash
                target.subject shouldBe "Release commit"
            }
        }
    }

    @Nested
    inner class Availability {
        @Test
        fun `tagCreationAvailable - should be true for an idle repository`() {
            // WHEN
            val result = tagCreationAvailable(state = state())

            // THEN
            result shouldBe true
        }

        @Test
        fun `tagCreationAvailable - should be false while another tag is being created`() {
            // WHEN
            val result = tagCreationAvailable(state = state(tagCreationInProgress = true))

            // THEN
            result shouldBe false
        }

        @Test
        fun `tagCreationAvailable - should be false during every git operation`() {
            // GIVEN
            val operations = GitOperationState.entries.filter { operation -> operation != GitOperationState.NONE }

            // WHEN
            val results = operations.map { operation -> tagCreationAvailable(state = state(operationState = operation)) }

            // THEN
            results shouldContainExactly List(operations.size) { false }
        }
    }
}