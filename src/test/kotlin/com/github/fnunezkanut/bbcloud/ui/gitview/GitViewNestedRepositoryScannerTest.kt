package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class GitViewNestedRepositoryScannerTest {
    @TempDir
    lateinit var tempDir: Path

    private fun repositoryFolder(name: String): Path {
        val folder = tempDir.resolve(name)
        Files.createDirectories(folder.resolve(".git"))
        return folder
    }

    private fun folderWithGitFile(name: String, content: String): Path {
        val folder = Files.createDirectories(tempDir.resolve(name))
        Files.writeString(folder.resolve(".git"), content)
        return folder
    }

    @Nested
    inner class Folders {
        @Test
        fun `scan - should find the repositories in the immediate child folders`() {
            // GIVEN
            val alpha = repositoryFolder(name = "alpha")
            val beta = repositoryFolder(name = "beta")
            Files.createDirectories(tempDir.resolve("docs"))

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result shouldContainExactly listOf(alpha, beta)
        }

        @Test
        fun `scan - should include the project folder when it is a repository`() {
            // GIVEN
            Files.createDirectories(tempDir.resolve(".git"))
            val libs = repositoryFolder(name = "libs")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result.toSet() shouldContainExactly setOf(tempDir.toAbsolutePath().normalize(), libs)
        }

        @Test
        fun `scan - should skip hidden child folders`() {
            // GIVEN
            repositoryFolder(name = ".cache")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `scan - should not look deeper than one level`() {
            // GIVEN
            repositoryFolder(name = "group/inner")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `scan - should skip a symbolic link to a repository`() {
            // GIVEN
            val target = Files.createDirectories(tempDir.resolve("elsewhere/my-repo/.git")).parent
            val workspace = Files.createDirectories(tempDir.resolve("workspace"))
            val linked = try {
                Files.createSymbolicLink(workspace.resolve("my-repo"), target)
            } catch (exception: IOException) {
                null
            } catch (exception: UnsupportedOperationException) {
                null
            }
            Assumptions.assumeTrue(linked != null, "Symbolic links are not supported here")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = workspace)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `scan - should return nothing for a missing folder`() {
            // GIVEN
            val missing = tempDir.resolve("missing")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = missing)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `scan - should order the repositories by folder name ignoring case`() {
            // GIVEN
            val zeta = repositoryFolder(name = "Zeta")
            val alpha = repositoryFolder(name = "alpha")
            val beta = repositoryFolder(name = "Beta")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result shouldContainExactly listOf(alpha, beta, zeta)
        }
    }

    @Nested
    inner class DotGitFile {
        @Test
        fun `scan - should include a submodule`() {
            // GIVEN
            val submodule = folderWithGitFile(name = "libs", content = "gitdir: ../.git/modules/libs\n")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result shouldContainExactly listOf(submodule)
        }

        @Test
        fun `scan - should skip a linked work tree`() {
            // GIVEN
            folderWithGitFile(name = "feature", content = "gitdir: /somewhere/my-repo/.git/worktrees/feature\n")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `scan - should skip a linked work tree with a Windows git dir`() {
            // GIVEN
            folderWithGitFile(name = "feature", content = "gitdir: C:\\repos\\my-repo\\.git\\worktrees\\feature\n")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `scan - should skip a git file without a git dir pointer`() {
            // GIVEN
            folderWithGitFile(name = "odd", content = "not a pointer\n")

            // WHEN
            val result = GitViewNestedRepositoryScanner.scan(basePath = tempDir)

            // THEN
            result.shouldBeEmpty()
        }
    }
}