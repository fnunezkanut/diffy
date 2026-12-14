package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.BranchWorktreeNameProblem
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverFolder
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class BranchWorktreeLayoutTest {
    private val root: Path = Path.of("/tmp/projects/.worktrees")
    private val repoSlug = "my-repo"

    private fun free(path: Path): LeftoverFolder {
        return LeftoverFolder.ABSENT
    }

    private fun notRepository(path: Path): Boolean {
        return false
    }

    private fun problem(
        name: String,
        registered: List<Path> = emptyList(),
        folderState: (Path) -> LeftoverFolder = ::free,
        isRepositoryFolder: (Path) -> Boolean = ::notRepository
    ): BranchWorktreeNameProblem? {
        return BranchWorktreeLayout.nameProblem(
            name = name,
            repoSlug = repoSlug,
            workTreeDirectory = root,
            registeredWorktreePaths = registered,
            folderState = folderState,
            isRepositoryFolder = isRepositoryFolder
        )
    }

    private fun suggestion(branchName: String, registered: List<Path> = emptyList(), folderState: (Path) -> LeftoverFolder = ::free): String {
        return BranchWorktreeLayout.suggestedName(
            branchName = branchName,
            repoSlug = repoSlug,
            workTreeDirectory = root,
            registeredWorktreePaths = registered,
            folderState = folderState,
            isRepositoryFolder = ::notRepository
        )
    }

    private fun pathOf(name: String): Path {
        return BranchWorktreeLayout.worktreePath(workTreeDirectory = root, repoSlug = repoSlug, name = name)
    }

    @Nested
    inner class SanitizeName {
        @Test
        fun `sanitizeName - should turn slashes into dashes`() {
            // GIVEN a branch name with a slash
            val branch = "feature/PROJ-482_pr2"

            // WHEN
            val name = BranchWorktreeLayout.sanitizeName(branchName = branch)

            // THEN
            name shouldBe "feature-PROJ-482_pr2"
        }

        @Test
        fun `sanitizeName - should collapse runs of dashes`() {
            // WHEN
            val name = BranchWorktreeLayout.sanitizeName(branchName = "a//b  c---d")

            // THEN
            name shouldBe "a-b-c-d"
        }

        @Test
        fun `sanitizeName - should strip leading and trailing dots and dashes`() {
            // WHEN
            val name = BranchWorktreeLayout.sanitizeName(branchName = "-.a.b.-")

            // THEN
            name shouldBe "a.b"
        }

        @Test
        fun `sanitizeName - should truncate a long name to 100 characters`() {
            // GIVEN
            val branch = "a".repeat(150)

            // WHEN
            val name = BranchWorktreeLayout.sanitizeName(branchName = branch)

            // THEN
            name shouldBe "a".repeat(BranchWorktreeLayout.MAX_NAME_LENGTH)
        }

        @Test
        fun `sanitizeName - should return an empty name for symbols only`() {
            // WHEN
            val name = BranchWorktreeLayout.sanitizeName(branchName = "@#/!")

            // THEN
            name shouldBe ""
        }
    }

    @Nested
    inner class Paths {
        @Test
        fun `worktreePath - should join the slug and the name under the root`() {
            // WHEN
            val path = BranchWorktreeLayout.worktreePath(workTreeDirectory = root, repoSlug = repoSlug, name = "feature-x")

            // THEN
            path shouldBe Path.of("/tmp/projects/.worktrees/my-repo--feature-x")
        }

        @Test
        fun `isBranchWorktreeFolder - should accept a direct child with a double dash name`() {
            // WHEN
            val result = BranchWorktreeLayout.isBranchWorktreeFolder(path = pathOf("feature-x"), workTreeDirectory = root)

            // THEN
            result shouldBe true
        }

        @Test
        fun `isBranchWorktreeFolder - should reject folders that are not branch work trees`() {
            assertSoftly {
                // GIVEN a pull request folder, a nested path, a path outside the root and a name without a double dash
                BranchWorktreeLayout.isBranchWorktreeFolder(path = root.resolve("my-repo--pr-12"), workTreeDirectory = root) shouldBe false
                BranchWorktreeLayout.isBranchWorktreeFolder(path = root.resolve("sub/my-repo--x"), workTreeDirectory = root) shouldBe false
                BranchWorktreeLayout.isBranchWorktreeFolder(path = Path.of("/tmp/other/my-repo--x"), workTreeDirectory = root) shouldBe false
                BranchWorktreeLayout.isBranchWorktreeFolder(path = root.resolve("my-repo-x"), workTreeDirectory = root) shouldBe false
            }
        }
    }

    @Nested
    inner class LeftoverFolders {
        @Test
        fun `leftoverFolder - should classify absent, empty, non-empty, file and symbolic link paths`(
            @TempDir temp: Path
        ) {
            // GIVEN one path of each kind
            val empty = Files.createDirectory(temp.resolve("empty"))
            val full = Files.createDirectory(temp.resolve("full"))
            Files.writeString(full.resolve("file.txt"), "x")
            val plainFile = Files.writeString(temp.resolve("plain.txt"), "x")
            val link = temp.resolve("link")
            val linkCreated = runCatching { Files.createSymbolicLink(link, empty) }.isSuccess
            assumeTrue(linkCreated)

            assertSoftly {
                // WHEN / THEN
                BranchWorktreeLayout.leftoverFolder(path = temp.resolve("missing")) shouldBe LeftoverFolder.ABSENT
                BranchWorktreeLayout.leftoverFolder(path = empty) shouldBe LeftoverFolder.EMPTY_DIRECTORY
                BranchWorktreeLayout.leftoverFolder(path = full) shouldBe LeftoverFolder.NOT_EMPTY
                BranchWorktreeLayout.leftoverFolder(path = plainFile) shouldBe LeftoverFolder.NOT_EMPTY
                BranchWorktreeLayout.leftoverFolder(path = link) shouldBe LeftoverFolder.SYMBOLIC_LINK
            }
        }

        @Test
        fun `leftoverActionFor - should remove only non-empty targets and prefer the Trash`() {
            assertSoftly {
                // WHEN / THEN every combination
                BranchWorktreeLayout.leftoverActionFor(LeftoverFolder.NOT_EMPTY, trashAvailable = true) shouldBe LeftoverAction.MOVE_TO_TRASH
                BranchWorktreeLayout.leftoverActionFor(LeftoverFolder.NOT_EMPTY, trashAvailable = false) shouldBe LeftoverAction.DELETE_PERMANENTLY
                for (folder in listOf(LeftoverFolder.ABSENT, LeftoverFolder.EMPTY_DIRECTORY, LeftoverFolder.SYMBOLIC_LINK)) {
                    BranchWorktreeLayout.leftoverActionFor(folder, trashAvailable = true) shouldBe LeftoverAction.NONE
                    BranchWorktreeLayout.leftoverActionFor(folder, trashAvailable = false) shouldBe LeftoverAction.NONE
                }
            }
        }
    }

    @Nested
    inner class NameProblems {
        @Test
        fun `nameProblem - should accept a free valid name`() {
            problem(name = "feature-x") shouldBe null
        }

        @Test
        fun `nameProblem - should report an empty name`() {
            problem(name = "  ") shouldBe BranchWorktreeNameProblem.EMPTY
        }

        @Test
        fun `nameProblem - should report invalid characters and bad starts`() {
            assertSoftly {
                problem(name = "a/b") shouldBe BranchWorktreeNameProblem.INVALID_CHARACTERS
                problem(name = ".hidden") shouldBe BranchWorktreeNameProblem.INVALID_CHARACTERS
                problem(name = "-dash") shouldBe BranchWorktreeNameProblem.INVALID_CHARACTERS
                problem(name = "..") shouldBe BranchWorktreeNameProblem.INVALID_CHARACTERS
            }
        }

        @Test
        fun `nameProblem - should report a name that is too long`() {
            problem(name = "a".repeat(101)) shouldBe BranchWorktreeNameProblem.TOO_LONG
        }

        @Test
        fun `nameProblem - should report a pull request style name`() {
            assertSoftly {
                problem(name = "pr-12") shouldBe BranchWorktreeNameProblem.RESERVED_PULL_REQUEST_NAME
                problem(name = "x--pr-5") shouldBe BranchWorktreeNameProblem.RESERVED_PULL_REQUEST_NAME
            }
        }

        @Test
        fun `nameProblem - should report a registered work tree, ignoring case`() {
            assertSoftly {
                problem(name = "feature-x", registered = listOf(pathOf("feature-x"))) shouldBe BranchWorktreeNameProblem.ALREADY_EXISTS
                problem(name = "feature-x", registered = listOf(pathOf("FEATURE-X"))) shouldBe BranchWorktreeNameProblem.ALREADY_EXISTS
            }
        }

        @Test
        fun `nameProblem - should report a symbolic link target`() {
            problem(name = "feature-x", folderState = { LeftoverFolder.SYMBOLIC_LINK }) shouldBe
                BranchWorktreeNameProblem.FOLDER_IS_SYMBOLIC_LINK
        }

        @Test
        fun `nameProblem - should report a non-empty repository folder`() {
            problem(
                name = "feature-x",
                folderState = { LeftoverFolder.NOT_EMPTY },
                isRepositoryFolder = { true }
            ) shouldBe BranchWorktreeNameProblem.FOLDER_IS_REPOSITORY
        }

        @Test
        fun `nameProblem - should leave a non-empty folder without a git directory to the consent checkbox`() {
            problem(
                name = "feature-x",
                folderState = { LeftoverFolder.NOT_EMPTY },
                isRepositoryFolder = { false }
            ) shouldBe null
        }
    }

    @Nested
    inner class SuggestedNames {
        @Test
        fun `suggestedName - should return the sanitized branch name`() {
            suggestion(branchName = "feature/login") shouldBe "feature-login"
        }

        @Test
        fun `suggestedName - should add a suffix to a reserved name`() {
            suggestion(branchName = "pr-12") shouldBe "pr-12-branch"
        }

        @Test
        fun `suggestedName - should use the fallback name for symbols only`() {
            suggestion(branchName = "@#!") shouldBe "branch"
        }

        @Test
        fun `suggestedName - should pick the next free numeric suffix`() {
            assertSoftly {
                suggestion(branchName = "feat", registered = listOf(pathOf("feat"))) shouldBe "feat-2"
                suggestion(branchName = "feat", registered = listOf(pathOf("feat"), pathOf("feat-2"))) shouldBe "feat-3"
            }
        }

        @Test
        fun `suggestedName - should skip a name whose folder is not empty`() {
            // GIVEN a non-empty folder at the base name
            val result = suggestion(
                branchName = "feat",
                folderState = { path -> if (path == pathOf("feat")) LeftoverFolder.NOT_EMPTY else LeftoverFolder.ABSENT }
            )

            // THEN
            result shouldBe "feat-2"
        }

        @Test
        fun `suggestedName - should use an empty folder as is`() {
            suggestion(branchName = "feat", folderState = { LeftoverFolder.EMPTY_DIRECTORY }) shouldBe "feat"
        }

        @Test
        fun `suggestedName - should truncate a long base so the suffix fits`() {
            // GIVEN a 100-character branch whose plain name is taken
            val branch = "a".repeat(100)

            // WHEN
            val result = suggestion(branchName = branch, registered = listOf(pathOf(branch)))

            // THEN
            assertSoftly {
                result.length shouldBe 100
                result shouldBe "a".repeat(98) + "-2"
            }
        }

        @Test
        fun `suggestedName - should return the base when every attempt is taken`() {
            // GIVEN every folder is a non-empty folder
            val result = suggestion(branchName = "feat", folderState = { LeftoverFolder.NOT_EMPTY })

            // THEN
            result shouldBe "feat"
        }
    }

    @Test
    fun `fallbackRepoSlug - should sanitize the main folder name or fall back to repo`() {
        assertSoftly {
            BranchWorktreeLayout.fallbackRepoSlug(mainWorktreePath = Path.of("/code/My Project")) shouldBe "My-Project"
            BranchWorktreeLayout.fallbackRepoSlug(mainWorktreePath = Path.of("/code/@@@")) shouldBe "repo"
        }
    }
}