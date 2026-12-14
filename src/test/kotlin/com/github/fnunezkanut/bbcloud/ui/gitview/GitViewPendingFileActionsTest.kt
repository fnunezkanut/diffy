package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewPendingFileActionsTest {
    private val repository = GitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo", remoteName = "origin")

    @Nested
    inner class CanDiscard {
        @Test
        fun `canDiscard - should allow modified entries`() {
            // GIVEN
            val unstaged = testEntry(path = "a", workTree = 'M')
            val staged = testEntry(path = "b", index = 'M', workTree = '.')
            val partial = testEntry(path = "c", index = 'M', workTree = 'M')

            // WHEN
            val unstagedResult = canDiscard(entry = unstaged, isInitialRepository = false)
            val stagedResult = canDiscard(entry = staged, isInitialRepository = false)
            val partialResult = canDiscard(entry = partial, isInitialRepository = false)

            // THEN
            assertSoftly {
                unstagedResult shouldBe true
                stagedResult shouldBe true
                partialResult shouldBe true
            }
        }

        @Test
        fun `canDiscard - should allow deleted entries`() {
            // GIVEN
            val unstaged = testEntry(path = "a", workTree = 'D')
            val staged = testEntry(path = "b", index = 'D', workTree = '.')

            // WHEN
            val unstagedResult = canDiscard(entry = unstaged, isInitialRepository = false)
            val stagedResult = canDiscard(entry = staged, isInitialRepository = false)

            // THEN
            assertSoftly {
                unstagedResult shouldBe true
                stagedResult shouldBe true
            }
        }

        @Test
        fun `canDiscard - should allow renamed and copied entries`() {
            // GIVEN
            val renamed = testEntry(path = "new", index = 'R', workTree = '.').copy(originalPath = "old")
            val copied = testEntry(path = "copy", index = 'C', workTree = '.').copy(originalPath = "source")

            // WHEN
            val renamedResult = canDiscard(entry = renamed, isInitialRepository = false)
            val copiedResult = canDiscard(entry = copied, isInitialRepository = false)

            // THEN
            assertSoftly {
                renamedResult shouldBe true
                copiedResult shouldBe true
            }
        }

        @Test
        fun `canDiscard - should reject untracked index-added and intent-to-add entries`() {
            // GIVEN
            val untracked = testEntry(path = "untracked", untracked = true)
            val indexAdded = testEntry(path = "added", index = 'A', workTree = '.')
            val addedAndModified = testEntry(path = "added-modified", index = 'A', workTree = 'M')
            val addedAndDeleted = testEntry(path = "added-deleted", index = 'A', workTree = 'D')
            val intentToAdd = testEntry(path = "intent", index = '.', workTree = 'A')

            // WHEN
            val untrackedResult = canDiscard(entry = untracked, isInitialRepository = false)
            val indexAddedResult = canDiscard(entry = indexAdded, isInitialRepository = false)
            val addedAndModifiedResult = canDiscard(entry = addedAndModified, isInitialRepository = false)
            val addedAndDeletedResult = canDiscard(entry = addedAndDeleted, isInitialRepository = false)
            val intentToAddResult = canDiscard(entry = intentToAdd, isInitialRepository = false)

            // THEN
            assertSoftly {
                untrackedResult shouldBe false
                indexAddedResult shouldBe false
                addedAndModifiedResult shouldBe false
                addedAndDeletedResult shouldBe false
                intentToAddResult shouldBe false
            }
        }

        @Test
        fun `canDiscard - should reject conflicted and submodule entries`() {
            // GIVEN
            val conflicted = testEntry(path = "conflicted", index = 'M', workTree = 'M', conflicted = true)
            val submodule = testEntry(path = "submodule", index = 'M', workTree = '.').copy(isSubmodule = true)

            // WHEN
            val conflictedResult = canDiscard(entry = conflicted, isInitialRepository = false)
            val submoduleResult = canDiscard(entry = submodule, isInitialRepository = false)

            // THEN
            assertSoftly {
                conflictedResult shouldBe false
                submoduleResult shouldBe false
            }
        }

        @Test
        fun `canDiscard - should reject every entry in an initial repository`() {
            // GIVEN
            val modified = testEntry(path = "modified", index = 'M', workTree = '.')
            val renamed = testEntry(path = "new", index = 'R', workTree = '.').copy(originalPath = "old")

            // WHEN
            val modifiedResult = canDiscard(entry = modified, isInitialRepository = true)
            val renamedResult = canDiscard(entry = renamed, isInitialRepository = true)

            // THEN
            assertSoftly {
                modifiedResult shouldBe false
                renamedResult shouldBe false
            }
        }
    }

    @Nested
    inner class CanRemove {
        @Test
        fun `canRemove - should allow untracked index-added and intent-to-add entries`() {
            // GIVEN
            val untracked = testEntry(path = "untracked", untracked = true)
            val indexAdded = testEntry(path = "added", index = 'A', workTree = '.')
            val intentToAdd = testEntry(path = "intent", index = '.', workTree = 'A')

            // WHEN
            val untrackedResult = canRemove(entry = untracked)
            val indexAddedResult = canRemove(entry = indexAdded)
            val intentToAddResult = canRemove(entry = intentToAdd)

            // THEN
            assertSoftly {
                untrackedResult shouldBe true
                indexAddedResult shouldBe true
                intentToAddResult shouldBe true
            }
        }

        @Test
        fun `canRemove - should reject existing non-new entries`() {
            // GIVEN
            val modified = testEntry(path = "modified", index = 'M', workTree = '.')
            val deleted = testEntry(path = "deleted", workTree = 'D')
            val renamed = testEntry(path = "renamed", index = 'R', workTree = '.').copy(originalPath = "old")

            // WHEN
            val modifiedResult = canRemove(entry = modified)
            val deletedResult = canRemove(entry = deleted)
            val renamedResult = canRemove(entry = renamed)

            // THEN
            assertSoftly {
                modifiedResult shouldBe false
                deletedResult shouldBe false
                renamedResult shouldBe false
            }
        }

        @Test
        fun `canRemove - should reject conflicted and submodule entries`() {
            // GIVEN
            val conflicted = testEntry(path = "conflicted", index = 'A', workTree = 'M', conflicted = true)
            val submodule = testEntry(path = "submodule", index = 'A', workTree = '.').copy(isSubmodule = true)

            // WHEN
            val conflictedResult = canRemove(entry = conflicted)
            val submoduleResult = canRemove(entry = submodule)

            // THEN
            assertSoftly {
                conflictedResult shouldBe false
                submoduleResult shouldBe false
            }
        }
    }

    @Nested
    inner class IsChecked {
        @Test
        fun `isChecked - should be true for staged and partially staged entries`() {
            // GIVEN
            val staged = testEntry(path = "staged", index = 'M', workTree = '.')
            val partial = testEntry(path = "partial", index = 'M', workTree = 'M')

            // WHEN
            val stagedResult = isChecked(entry = staged)
            val partialResult = isChecked(entry = partial)

            // THEN
            assertSoftly {
                stagedResult shouldBe true
                partialResult shouldBe true
            }
        }

        @Test
        fun `isChecked - should be false for unstaged untracked and conflicted entries`() {
            // GIVEN
            val unstaged = testEntry(path = "unstaged", workTree = 'M')
            val untracked = testEntry(path = "untracked", untracked = true)
            val conflicted = testEntry(path = "conflicted", index = 'M', workTree = '.', conflicted = true)

            // WHEN
            val unstagedResult = isChecked(entry = unstaged)
            val untrackedResult = isChecked(entry = untracked)
            val conflictedResult = isChecked(entry = conflicted)

            // THEN
            assertSoftly {
                unstagedResult shouldBe false
                untrackedResult shouldBe false
                conflictedResult shouldBe false
            }
        }
    }

    @Nested
    inner class CanStash {
        @Test
        fun `canStash - should allow checked files including staged new files`() {
            // GIVEN
            val staged = testEntry(path = "staged", index = 'M', workTree = '.')
            val partial = testEntry(path = "partial", index = 'M', workTree = 'M')
            val added = testEntry(path = "added", index = 'A', workTree = '.')

            // WHEN
            val stagedResult = canStash(entry = staged)
            val partialResult = canStash(entry = partial)
            val addedResult = canStash(entry = added)

            // THEN
            assertSoftly {
                stagedResult shouldBe true
                partialResult shouldBe true
                addedResult shouldBe true
            }
        }

        @Test
        fun `canStash - should reject unchecked untracked conflicted and submodule entries`() {
            // GIVEN
            val unstaged = testEntry(path = "unstaged", workTree = 'M')
            val untracked = testEntry(path = "untracked", untracked = true)
            val conflicted = testEntry(path = "conflicted", index = 'M', workTree = '.', conflicted = true)
            val submodule = testEntry(path = "submodule", index = 'M', workTree = '.').copy(isSubmodule = true)

            // WHEN
            val unstagedResult = canStash(entry = unstaged)
            val untrackedResult = canStash(entry = untracked)
            val conflictedResult = canStash(entry = conflicted)
            val submoduleResult = canStash(entry = submodule)

            // THEN
            assertSoftly {
                unstagedResult shouldBe false
                untrackedResult shouldBe false
                conflictedResult shouldBe false
                submoduleResult shouldBe false
            }
        }
    }

    @Nested
    inner class DiscardPaths {
        @Test
        fun `discardPaths - should include new and original paths of renames`() {
            // GIVEN
            val modified = testEntry(path = "modified", index = 'M', workTree = '.')
            val renamed = testEntry(path = "new", index = 'R', workTree = '.').copy(originalPath = "old")

            // WHEN
            val paths = discardPaths(entries = listOf(modified, renamed))

            // THEN
            paths shouldContainExactly listOf("modified", "new", "old")
        }

        @Test
        fun `discardPaths - should return distinct paths`() {
            // GIVEN
            val first = testEntry(path = "same", index = 'R', workTree = '.').copy(originalPath = "original")
            val second = testEntry(path = "same", index = 'M', workTree = '.')

            // WHEN
            val paths = discardPaths(entries = listOf(first, second))

            // THEN
            paths shouldContainExactly listOf("same", "original")
        }
    }

    @Nested
    inner class StashPaths {
        @Test
        fun `stashPaths - should include both paths of a checked rename`() {
            // GIVEN
            val modified = testEntry(path = "modified", index = 'M', workTree = '.')
            val renamed = testEntry(path = "new", index = 'R', workTree = '.').copy(originalPath = "old")
            val state = GitViewUiState(
                repository = repository,
                statusEntries = listOf(modified, renamed)
            )

            // WHEN
            val paths = stashPaths(state = state)

            // THEN
            paths shouldContainExactly listOf("modified", "new", "old")
        }

        @Test
        fun `stashPaths - should leave unchecked entries out and remove duplicates`() {
            // GIVEN
            val unchecked = testEntry(path = "unchecked", workTree = 'M')
            val first = testEntry(path = "same", index = 'R', workTree = '.').copy(originalPath = "original")
            val second = testEntry(path = "same", index = 'M', workTree = '.')
            val state = GitViewUiState(
                repository = repository,
                statusEntries = listOf(unchecked, first, second)
            )

            // WHEN
            val paths = stashPaths(state = state)

            // THEN
            paths shouldContainExactly listOf("same", "original")
        }
    }

    @Nested
    inner class PendingFileSelection {
        @Test
        fun `pendingFileSelection - should split a mixed checked set`() {
            // GIVEN
            val stagedModified = testEntry(path = "modified", index = 'M', workTree = '.')
            val stagedAdded = testEntry(path = "added", index = 'A', workTree = '.')
            val renamed = testEntry(path = "new", index = 'R', workTree = '.').copy(originalPath = "old")
            val submodule = testEntry(path = "submodule", index = 'M', workTree = '.').copy(isSubmodule = true)
            val unchecked = testEntry(path = "unchecked", workTree = 'M')
            val state = GitViewUiState(
                repository = repository,
                branchInfo = testBranchInfo(),
                statusEntries = listOf(stagedModified, stagedAdded, renamed, submodule, unchecked)
            )

            // WHEN
            val selection = pendingFileSelection(state = state)

            // THEN
            assertSoftly {
                selection.checked shouldContainExactly listOf(stagedModified, stagedAdded, renamed, submodule)
                selection.discardable shouldContainExactly listOf(stagedModified, renamed)
                selection.removable shouldContainExactly listOf(stagedAdded)
                selection.stashable shouldContainExactly listOf(stagedModified, stagedAdded, renamed)
            }
        }

        @Test
        fun `pendingFileSelection - should exclude conflicted entries from the checked set`() {
            // GIVEN
            val conflicted = testEntry(path = "conflicted", index = 'M', workTree = '.', conflicted = true)
            val state = GitViewUiState(
                repository = repository,
                branchInfo = testBranchInfo(),
                statusEntries = listOf(conflicted)
            )

            // WHEN
            val selection = pendingFileSelection(state = state)

            // THEN
            assertSoftly {
                selection.checked shouldContainExactly emptyList()
                selection.discardable shouldContainExactly emptyList()
                selection.removable shouldContainExactly emptyList()
                selection.stashable shouldContainExactly emptyList()
            }
        }
    }

    @Nested
    inner class StashSelectedEnabled {
        private fun state(
            workingTreeSelected: Boolean = true,
            entries: List<GitStatusEntry> = listOf(testEntry(path = "staged", index = 'M', workTree = '.')),
            stashInProgress: Boolean = false,
            stagingInProgress: Boolean = false,
            commitInProgress: Boolean = false
        ): GitViewUiState {
            return GitViewUiState(
                repository = repository,
                statusEntries = entries,
                workingTreeSelected = workingTreeSelected,
                stashInProgress = stashInProgress,
                stagingInProgress = stagingInProgress,
                commitInProgress = commitInProgress
            )
        }

        @Test
        fun `stashSelectedEnabled - should be true with a staged file`() {
            // WHEN
            val enabled = stashSelectedEnabled(state = state())

            // THEN
            enabled shouldBe true
        }

        @Test
        fun `stashSelectedEnabled - should be false when the Uncommitted changes row is not selected`() {
            // WHEN
            val enabled = stashSelectedEnabled(state = state(workingTreeSelected = false))

            // THEN
            enabled shouldBe false
        }

        @Test
        fun `stashSelectedEnabled - should be false without a checked file`() {
            // GIVEN
            val entries = listOf(testEntry(path = "unstaged", workTree = 'M'))

            // WHEN
            val enabled = stashSelectedEnabled(state = state(entries = entries))

            // THEN
            enabled shouldBe false
        }

        @Test
        fun `stashSelectedEnabled - should be false while any write is in progress`() {
            // WHEN
            val stashing = stashSelectedEnabled(state = state(stashInProgress = true))
            val staging = stashSelectedEnabled(state = state(stagingInProgress = true))
            val committing = stashSelectedEnabled(state = state(commitInProgress = true))

            // THEN
            assertSoftly {
                stashing shouldBe false
                staging shouldBe false
                committing shouldBe false
            }
        }
    }

    @Nested
    inner class PendingFileActionsEnabled {
        @Test
        fun `pendingFileActionsEnabled - should be true when no write is running`() {
            // GIVEN
            val state = GitViewUiState(repository = repository)

            // WHEN
            val enabled = pendingFileActionsEnabled(state = state)

            // THEN
            enabled shouldBe true
        }

        @Test
        fun `pendingFileActionsEnabled - should be false while staging is in progress`() {
            // GIVEN
            val state = GitViewUiState(repository = repository, stagingInProgress = true)

            // WHEN
            val enabled = pendingFileActionsEnabled(state = state)

            // THEN
            enabled shouldBe false
        }

        @Test
        fun `pendingFileActionsEnabled - should be false while committing is in progress`() {
            // GIVEN
            val state = GitViewUiState(repository = repository, commitInProgress = true)

            // WHEN
            val enabled = pendingFileActionsEnabled(state = state)

            // THEN
            enabled shouldBe false
        }
    }
}