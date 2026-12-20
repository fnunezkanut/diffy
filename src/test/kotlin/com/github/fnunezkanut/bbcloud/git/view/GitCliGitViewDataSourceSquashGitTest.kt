package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Runs the squash plumbing against a real temporary repository and bare remote. It is skipped when git is not
 * installed. The runners use plain processes so the test needs no IntelliJ application.
 */
@Tag("unit")
class GitCliGitViewDataSourceSquashGitTest {
    @TempDir
    lateinit var temp: Path

    private lateinit var repository: Path
    private lateinit var bare: Path
    private lateinit var dataSource: GitCliGitViewDataSource

    @BeforeEach
    fun setUp() {
        Assumptions.assumeTrue(gitAvailable(), "git is not installed")
        bare = temp.resolve("origin.git")
        repository = temp.resolve("repo")
        git(directory = temp, args = listOf("init", "--bare", bare.toString()))
        git(directory = temp, args = listOf("init", "-b", "main", repository.toString()))
        git(directory = repository, args = listOf("config", "user.name", "Test User"))
        git(directory = repository, args = listOf("config", "user.email", "test@example.com"))
        git(directory = repository, args = listOf("config", "commit.gpgSign", "false"))
        git(directory = repository, args = listOf("remote", "add", "origin", bare.toString()))
        dataSource = GitCliGitViewDataSource(
            project = null,
            root = repository,
            processRunner = DirectProcessRunner,
            writeRunner = DirectGitCommandRunner,
            ioDispatcher = Dispatchers.IO
        )
    }

    @Test
    fun `squashCommits - should keep the tip tree and working tree changes and use the oldest author`() {
        runBlocking {
            // GIVEN
            commit(file = "a.txt", text = "one", message = "c1", author = "Author 1", date = "1700000001 +0000")
            commit(file = "a.txt", text = "two", message = "c2", author = "Author 2", date = "1700000002 +0000")
            commit(file = "a.txt", text = "three", message = "c3", author = "Author 3", date = "1700000003 +0000")
            commit(file = "a.txt", text = "four", message = "c4", author = "Author 4", date = "1700000004 +0000")
            commit(file = "a.txt", text = "five", message = "c5", author = "Author 5", date = "1700000005 +0000")
            val commits = revList(repository)
            val oldest = commits[2]
            val base = commits[3]
            val treeBefore = git(directory = repository, args = listOf("rev-parse", "HEAD^{tree}"))
            val authorBefore = git(
                directory = repository,
                args = listOf("show", "-s", "--format=%an%x1f%ae%x1f%ad", "--date=raw", oldest)
            )
            Files.writeString(repository.resolve("a.txt"), "staged")
            git(directory = repository, args = listOf("add", "a.txt"))
            Files.writeString(repository.resolve("a.txt"), "unstaged")
            Files.writeString(repository.resolve("untracked.txt"), "new")
            val statusBefore = git(directory = repository, args = listOf("status", "--porcelain"))

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = commits[0],
                newestHash = commits[0],
                oldestHash = oldest,
                baseHash = base,
                message = "Combined"
            )

            // THEN
            val squash = (result as GitViewResult.Success).value
            revList(repository).size shouldBe 3
            git(directory = repository, args = listOf("log", "-1", "--format=%B")).trim() shouldBe "Combined"
            git(directory = repository, args = listOf("rev-parse", "HEAD^{tree}")) shouldBe treeBefore
            git(directory = repository, args = listOf("status", "--porcelain")) shouldBe statusBefore
            git(
                directory = repository,
                args = listOf("show", "-s", "--format=%an%x1f%ae%x1f%ad", "--date=raw", "HEAD")
            ) shouldBe authorBefore
            squash.previousTipHash shouldBe commits[0]
        }
    }

    @Test
    fun `squashCommits - should recreate descendants with their messages authors and dates`() {
        runBlocking {
            // GIVEN
            commit(file = "a.txt", text = "one", message = "c1", author = "Author 1", date = "1700000001 +0000")
            commit(file = "a.txt", text = "two", message = "c2", author = "Author 2", date = "1700000002 +0000")
            commit(file = "a.txt", text = "three", message = "c3", author = "Author 3", date = "1700000003 +0000")
            commit(file = "a.txt", text = "four", message = "c4", author = "Author 4", date = "1700000004 +0000")
            commit(file = "a.txt", text = "five", message = "c5", author = "Author 5", date = "1700000005 +0000")
            val commits = revList(repository)
            val tipAuthor = git(
                directory = repository,
                args = listOf("show", "-s", "--format=%an%x1f%ae%x1f%ad", "--date=raw", commits[0])
            )

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = commits[0],
                newestHash = commits[1],
                oldestHash = commits[2],
                baseHash = commits[3],
                message = "Combined"
            )

            // THEN
            (result as GitViewResult.Success).value.rewritten.keys shouldBe setOf(commits[1], commits[2], commits[0])
            revList(repository).size shouldBe 4
            val subjects = git(directory = repository, args = listOf("log", "--format=%s")).lines()
            subjects shouldContainExactly listOf("c5", "Combined", "c2", "c1")
            git(
                directory = repository,
                args = listOf("show", "-s", "--format=%an%x1f%ae%x1f%ad", "--date=raw", "HEAD")
            ) shouldBe tipAuthor
        }
    }

    @Test
    fun `updateRefs - should move a lightweight tag to the rewritten commit`() {
        runBlocking {
            // GIVEN
            commit(file = "a.txt", text = "one", message = "c1", author = "Author 1", date = "1700000001 +0000")
            commit(file = "a.txt", text = "two", message = "c2", author = "Author 2", date = "1700000002 +0000")
            commit(file = "a.txt", text = "three", message = "c3", author = "Author 3", date = "1700000003 +0000")
            val commits = revList(repository)
            git(directory = repository, args = listOf("tag", "v1", commits[1]))
            val squash = (
                dataSource.squashCommits(
                    branch = "main",
                    expectedTipHash = commits[0],
                    newestHash = commits[0],
                    oldestHash = commits[1],
                    baseHash = commits[2],
                    message = "Combined"
                ) as GitViewResult.Success
            ).value

            // WHEN
            val result = dataSource.updateRefs(
                updates = listOf(
                    GitRefUpdate(
                        fullName = "refs/tags/v1",
                        newHash = squash.rewritten.getValue(commits[1]),
                        expectedOldHash = commits[1]
                    )
                ),
                reason = "diffy: squash"
            )

            // THEN
            (result as GitViewResult.Success).value.single().updated shouldBe true
            git(directory = repository, args = listOf("rev-parse", "v1")) shouldBe squash.rewritten.getValue(commits[1])
        }
    }

    @Test
    fun `forcePushWithLease - should update the remote and reject a stale lease`() {
        runBlocking {
            // GIVEN
            createFeatureBranchWithRemote()
            commit(file = "a.txt", text = "three", message = "c3", author = "Author 3", date = "1700000003 +0000")
            commit(file = "a.txt", text = "four", message = "c4", author = "Author 4", date = "1700000004 +0000")
            val commits = revList(repository)
            val remoteTip = git(directory = bare, args = listOf("rev-parse", "refs/heads/feature/x"))
            val squash = (
                dataSource.squashCommits(
                    branch = "feature/x",
                    expectedTipHash = commits[0],
                    newestHash = commits[0],
                    oldestHash = commits[1],
                    baseHash = commits[2],
                    message = "Combined"
                ) as GitViewResult.Success
            ).value

            // WHEN
            val pushed = dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "feature/x",
                remoteBranch = "feature/x",
                expectedRemoteHash = remoteTip,
                isProtected = false
            )

            // THEN
            (pushed as GitViewResult.Success).value.accepted shouldBe true
            git(directory = bare, args = listOf("rev-parse", "refs/heads/feature/x")) shouldBe squash.newTipHash

            // GIVEN
            val otherClone = temp.resolve("other")
            git(directory = temp, args = listOf("clone", "--branch", "feature/x", bare.toString(), otherClone.toString()))
            git(directory = otherClone, args = listOf("config", "user.name", "Other"))
            git(directory = otherClone, args = listOf("config", "user.email", "other@example.com"))
            commit(
                directory = otherClone,
                file = "b.txt",
                text = "other",
                message = "other",
                author = "Other",
                date = "1700000006 +0000"
            )
            git(directory = otherClone, args = listOf("push", "origin", "feature/x"))
            val advanced = git(directory = bare, args = listOf("rev-parse", "refs/heads/feature/x"))

            // WHEN
            val stale = dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "feature/x",
                remoteBranch = "feature/x",
                expectedRemoteHash = squash.newTipHash,
                isProtected = false
            )

            // THEN
            (stale as GitViewResult.Success).value.accepted shouldBe false
            git(directory = bare, args = listOf("rev-parse", "refs/heads/feature/x")) shouldBe advanced
        }
    }

    @Test
    fun `undo - should restore the branch and remote after a squash`() {
        runBlocking {
            // GIVEN
            createFeatureBranchWithRemote()
            commit(file = "a.txt", text = "three", message = "c3", author = "Author 3", date = "1700000003 +0000")
            commit(file = "a.txt", text = "four", message = "c4", author = "Author 4", date = "1700000004 +0000")
            val commits = revList(repository)
            val remoteTip = git(directory = bare, args = listOf("rev-parse", "refs/heads/feature/x"))
            val squash = (
                dataSource.squashCommits(
                    branch = "feature/x",
                    expectedTipHash = commits[0],
                    newestHash = commits[0],
                    oldestHash = commits[1],
                    baseHash = commits[2],
                    message = "Combined"
                ) as GitViewResult.Success
            ).value
            dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "feature/x",
                remoteBranch = "feature/x",
                expectedRemoteHash = remoteTip,
                isProtected = false
            )

            // WHEN
            val restored = dataSource.updateRefs(
                updates = listOf(
                    GitRefUpdate(
                        fullName = "refs/heads/feature/x",
                        newHash = squash.previousTipHash,
                        expectedOldHash = squash.newTipHash
                    )
                ),
                reason = "diffy: undo squash"
            )
            val pushed = dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "feature/x",
                remoteBranch = "feature/x",
                expectedRemoteHash = squash.newTipHash,
                isProtected = false
            )

            // THEN
            (restored as GitViewResult.Success).value.single().updated shouldBe true
            (pushed as GitViewResult.Success).value.accepted shouldBe true
            git(directory = repository, args = listOf("rev-parse", "HEAD")) shouldBe squash.previousTipHash
            git(directory = bare, args = listOf("rev-parse", "refs/heads/feature/x")) shouldBe squash.previousTipHash
        }
    }

    private fun createFeatureBranchWithRemote() {
        commit(file = "a.txt", text = "one", message = "c1", author = "Author 1", date = "1700000001 +0000")
        commit(file = "a.txt", text = "two", message = "c2", author = "Author 2", date = "1700000002 +0000")
        git(directory = repository, args = listOf("checkout", "-b", "feature/x"))
        git(directory = repository, args = listOf("push", "-u", "origin", "feature/x"))
    }

    private fun commit(directory: Path = repository, file: String, text: String, message: String, author: String, date: String) {
        Files.writeString(directory.resolve(file), text)
        git(directory = directory, args = listOf("add", file))
        git(
            directory = directory,
            args = listOf("commit", "-m", message),
            environment = mapOf(
                "GIT_AUTHOR_NAME" to author,
                "GIT_AUTHOR_EMAIL" to "${author.lowercase().replace(' ', '.')}@example.com",
                "GIT_AUTHOR_DATE" to date,
                "GIT_COMMITTER_NAME" to author,
                "GIT_COMMITTER_EMAIL" to "${author.lowercase().replace(' ', '.')}@example.com",
                "GIT_COMMITTER_DATE" to date
            )
        )
    }

    private fun revList(directory: Path): List<String> {
        return git(directory = directory, args = listOf("rev-list", "HEAD")).lines().filter { it.isNotBlank() }
    }

    private fun git(directory: Path, args: List<String>, environment: Map<String, String> = emptyMap()): String {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .apply { environment().putAll(environment) }
            .start()
        val output = String(process.inputStream.readAllBytes(), Charsets.UTF_8)
        check(process.waitFor(60, TimeUnit.SECONDS)) { "git timed out: $args" }
        check(process.exitValue() == 0) { "git ${args.firstOrNull()} failed: $output" }
        return output.trim()
    }

    private fun gitAvailable(): Boolean {
        return try {
            val process = ProcessBuilder("git", "--version").start()
            process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0
        } catch (exception: Exception) {
            false
        }
    }

    private object DirectProcessRunner : GitViewProcessRunner {
        override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
            return run(workingDir = workingDir, arguments = arguments, environment = emptyMap())
        }

        override fun run(workingDir: Path, arguments: List<String>, environment: Map<String, String>): GitProcessOutput {
            val process = ProcessBuilder(listOf("git") + arguments)
                .directory(workingDir.toFile())
                .apply { environment().putAll(environment) }
                .start()
            val stdout = process.inputStream.readAllBytes()
            val stderr = process.errorStream.readAllBytes()
            val finished = process.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            return GitProcessOutput(
                exitCode = if (finished) process.exitValue() else -1,
                stdout = stdout,
                stderr = String(stderr, Charsets.UTF_8),
                timedOut = !finished
            )
        }
    }

    private object DirectGitCommandRunner : GitCommandRunner {
        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            val process = ProcessBuilder(listOf("git", command.name()) + parameters)
                .directory(workingDir.toFile())
                .apply { environment()["GIT_TERMINAL_PROMPT"] = "0" }
                .start()
            val stdout = String(process.inputStream.readAllBytes(), Charsets.UTF_8)
            val stderr = String(process.errorStream.readAllBytes(), Charsets.UTF_8)
            val finished = process.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            return GitCommandResult(
                success = finished && process.exitValue() == 0,
                combinedOutput = stdout + stderr,
                exitCode = if (finished) process.exitValue() else -1
            )
        }
    }
}