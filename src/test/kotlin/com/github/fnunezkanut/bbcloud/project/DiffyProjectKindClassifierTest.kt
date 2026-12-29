package com.github.fnunezkanut.bbcloud.project

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class DiffyProjectKindClassifierTest {
    private val workTreeDirectory = Path.of("/home/dev/Projects/.worktrees")

    @Nested
    inner class Classify {
        @Test
        fun `classify - a main clone is a normal project`() {
            // GIVEN
            val projectBasePath = Path.of("/home/dev/Projects/my-repo")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = false
            )

            // THEN
            kind shouldBe DiffyProjectKind.Normal
        }

        @Test
        fun `classify - the default project without a base path is a normal project`() {
            // GIVEN
            val projectBasePath: Path? = null

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = true
            )

            // THEN
            kind shouldBe DiffyProjectKind.Normal
        }

        @Test
        fun `classify - a linked pr folder under the work tree root is a pull request work tree`() {
            // GIVEN
            val projectBasePath = workTreeDirectory.resolve("my-repo--pr-42")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = true
            )

            // THEN
            kind shouldBe DiffyProjectKind.PullRequestWorktree(repoSlug = "my-repo", prNumber = 42)
        }

        @Test
        fun `classify - a pr folder that is not a linked work tree is a normal project`() {
            // GIVEN
            val projectBasePath = workTreeDirectory.resolve("my-repo--pr-42")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = false
            )

            // THEN
            kind shouldBe DiffyProjectKind.Normal
        }

        @Test
        fun `classify - a linked pr folder outside the work tree root is another kind of work tree`() {
            // GIVEN
            val projectBasePath = Path.of("/home/dev/elsewhere/my-repo--pr-42")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = true
            )

            // THEN
            kind shouldBe DiffyProjectKind.Other
        }

        @Test
        fun `classify - a branch work tree under the work tree root is a branch work tree`() {
            // GIVEN
            val projectBasePath = workTreeDirectory.resolve("my-repo--login-fix")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = true
            )

            // THEN
            kind shouldBe DiffyProjectKind.BranchWorktree
        }

        @Test
        fun `classify - a work tree made elsewhere is another kind of work tree`() {
            // GIVEN
            val projectBasePath = Path.of("/home/dev/Projects/my-repo-feature")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(
                projectBasePath = projectBasePath,
                workTreeDirectory = workTreeDirectory,
                isLinkedWorktree = true
            )

            // THEN
            kind shouldBe DiffyProjectKind.Other
        }

        @Test
        fun `classify - without a work tree root every linked work tree is another kind of work tree`() {
            // GIVEN
            val projectBasePath = workTreeDirectory.resolve("my-repo--pr-42")

            // WHEN
            val kind = DiffyProjectKindClassifier.classify(projectBasePath = projectBasePath, workTreeDirectory = null, isLinkedWorktree = true)

            // THEN
            kind shouldBe DiffyProjectKind.Other
        }
    }

    @Nested
    inner class GitFile {
        @Test
        fun `isLinkedWorktreeGitFile - tells work tree pointers from submodule pointers`() {
            // GIVEN
            val absoluteWorktree = "gitdir: /home/dev/Projects/my-repo/.git/worktrees/my-repo--pr-42\n"
            val relativeWorktree = "gitdir: ../../my-repo/.git/worktrees/login-fix"
            val submodule = "gitdir: ../.git/modules/lib"
            val garbage = "not a pointer"

            // WHEN / THEN
            assertSoftly {
                DiffyProjectKindClassifier.isLinkedWorktreeGitFile(content = absoluteWorktree) shouldBe true
                DiffyProjectKindClassifier.isLinkedWorktreeGitFile(content = relativeWorktree) shouldBe true
                DiffyProjectKindClassifier.isLinkedWorktreeGitFile(content = submodule) shouldBe false
                DiffyProjectKindClassifier.isLinkedWorktreeGitFile(content = garbage) shouldBe false
                DiffyProjectKindClassifier.isLinkedWorktreeGitFile(content = "") shouldBe false
            }
        }
    }

    @Nested
    inner class Read {
        @Test
        fun `read - reads each kind from the disk`(
            @TempDir temp: Path
        ) {
            // GIVEN
            val root = temp.resolve(".worktrees")
            val mainClone = Files.createDirectories(temp.resolve("my-repo"))
            Files.createDirectories(mainClone.resolve(".git"))
            val prWorktree = Files.createDirectories(root.resolve("my-repo--pr-7"))
            Files.writeString(prWorktree.resolve(".git"), "gitdir: $mainClone/.git/worktrees/my-repo--pr-7\n")
            val branchWorktree = Files.createDirectories(root.resolve("my-repo--login-fix"))
            Files.writeString(branchWorktree.resolve(".git"), "gitdir: $mainClone/.git/worktrees/my-repo--login-fix\n")
            val submodule = Files.createDirectories(mainClone.resolve("lib"))
            Files.writeString(submodule.resolve(".git"), "gitdir: ../.git/modules/lib\n")
            val noGit = Files.createDirectories(temp.resolve("notes"))
            val elsewhere = Files.createDirectories(temp.resolve("my-repo-feature"))
            Files.writeString(elsewhere.resolve(".git"), "gitdir: $mainClone/.git/worktrees/my-repo-feature\n")

            // WHEN
            fun kindOf(path: Path): DiffyProjectKind {
                return DiffyProjectKindClassifier.read(projectBasePath = path.toString(), workTreeDirectory = root.toString())
            }

            // THEN
            assertSoftly {
                kindOf(path = mainClone) shouldBe DiffyProjectKind.Normal
                kindOf(path = prWorktree) shouldBe DiffyProjectKind.PullRequestWorktree(repoSlug = "my-repo", prNumber = 7)
                kindOf(path = branchWorktree) shouldBe DiffyProjectKind.BranchWorktree
                kindOf(path = elsewhere) shouldBe DiffyProjectKind.Other
                kindOf(path = submodule) shouldBe DiffyProjectKind.Normal
                kindOf(path = noGit) shouldBe DiffyProjectKind.Normal
                DiffyProjectKindClassifier.read(projectBasePath = null, workTreeDirectory = root.toString()) shouldBe DiffyProjectKind.Normal
            }
        }
    }
}