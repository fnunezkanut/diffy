package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.RebaseBackupResult
import com.github.fnunezkanut.bbcloud.git.RebaseBackupWriter
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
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
import kotlin.time.Instant

/**
 * Runs the rebase backup reads and writes against a real temporary repository and bare remote. Skipped when git is
 * not installed. The runners use plain processes, so no IntelliJ application is needed.
 */
@Tag("unit")
class GitCliGitViewDataSourceRebaseBackupGitTest {
    @TempDir
    lateinit var temp: Path

    private lateinit var repository: Path
    private lateinit var dataSource: GitCliGitViewDataSource

    @BeforeEach
    fun setUp() {
        Assumptions.assumeTrue(gitAvailable(), "git is not installed")
        val bare = temp.resolve("origin.git")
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
    fun `loadCommits - should not list a commit reachable only from a backup ref`() {
        runBlocking {
            // GIVEN
            commit(file = "a.txt", text = "one", message = "c1", date = "1700000001 +0000")
            git(directory = repository, args = listOf("push", "-u", "origin", "main"))
            git(directory = repository, args = listOf("checkout", "-b", "feature/backup"))
            commit(file = "a.txt", text = "two", message = "backup only", date = "1700000002 +0000")
            val orphan = git(directory = repository, args = listOf("rev-parse", "HEAD"))
            git(directory = repository, args = listOf("update-ref", "refs/diffy/backups/pr-7/1700000000000", orphan))
            git(directory = repository, args = listOf("checkout", "main"))
            git(directory = repository, args = listOf("branch", "-D", "feature/backup"))

            // WHEN
            val withRemotes = dataSource.loadCommits(
                scope = HistoryScope(includeRemotes = true),
                order = HistoryOrder.DATE,
                limit = 100,
                skip = 0,
                remoteNames = listOf("origin")
            )
            val withoutRemotes = dataSource.loadCommits(
                scope = HistoryScope(includeRemotes = false),
                order = HistoryOrder.DATE,
                limit = 100,
                skip = 0,
                remoteNames = listOf("origin")
            )

            // THEN
            assertSoftly {
                withRemotes.shouldBeInstanceOf<GitViewResult.Success<List<GitLogCommit>>>()
                withoutRemotes.shouldBeInstanceOf<GitViewResult.Success<List<GitLogCommit>>>()
                withRemotes.value.map { it.hash } shouldNotContain orphan
                withoutRemotes.value.map { it.hash } shouldNotContain orphan
            }
        }
    }

    @Test
    fun `loadCommits - should succeed with no commits in both scopes`() {
        runBlocking {
            // WHEN
            val withRemotes = dataSource.loadCommits(
                scope = HistoryScope(includeRemotes = true),
                order = HistoryOrder.DATE,
                limit = 100,
                skip = 0,
                remoteNames = emptyList()
            )
            val withoutRemotes = dataSource.loadCommits(
                scope = HistoryScope(includeRemotes = false),
                order = HistoryOrder.DATE,
                limit = 100,
                skip = 0,
                remoteNames = emptyList()
            )

            // THEN
            assertSoftly {
                withRemotes shouldBe GitViewResult.Success(value = emptyList())
                withoutRemotes shouldBe GitViewResult.Success(value = emptyList())
            }
        }
    }

    @Test
    fun `loadRebaseBackups - should list the snapshot written by RebaseBackupWriter`() {
        runBlocking {
            // GIVEN
            commit(file = "a.txt", text = "one", message = "c1", date = "1700000001 +0000")
            val head = git(directory = repository, args = listOf("rev-parse", "HEAD"))
            Files.writeString(repository.resolve("a.txt"), "dirty")
            val writer = RebaseBackupWriter(
                gitRunner = DirectGitCommandRunner,
                clock = { Instant.fromEpochMilliseconds(1_700_000_000_000) }
            )

            // WHEN
            val written = writer.create(project = null, workTree = repository, pullRequestId = 7)
            val backups = dataSource.loadRebaseBackups()

            // THEN
            val created = written.shouldBeInstanceOf<RebaseBackupResult.Created>()
            val entry = (backups as GitViewResult.Success<List<RebaseBackupEntry>>).value.single()
            assertSoftly {
                entry.pullRequestId shouldBe 7
                entry.createdAt shouldBe Instant.fromEpochMilliseconds(1_700_000_000_000)
                entry.headRef shouldBe created.headRef
                entry.headHash shouldBe head
                entry.wipRef shouldBe created.wipRef
                (entry.wipHash != null) shouldBe true
            }
        }
    }

    @Test
    fun `rollback steps - should restore the commit and uncommitted changes and keep an untracked file`() {
        runBlocking {
            // GIVEN
            commit(file = "a.txt", text = "one", message = "c1", date = "1700000001 +0000")
            val c1 = git(directory = repository, args = listOf("rev-parse", "HEAD"))
            Files.writeString(repository.resolve("a.txt"), "dirty")
            val writer = RebaseBackupWriter(
                gitRunner = DirectGitCommandRunner,
                clock = { Instant.fromEpochMilliseconds(1_700_000_000_000) }
            )
            val written = writer.create(project = null, workTree = repository, pullRequestId = 7)
            val backup = (written as RebaseBackupResult.Created)
            commit(file = "a.txt", text = "two", message = "c2", date = "1700000002 +0000")
            val c2 = git(directory = repository, args = listOf("rev-parse", "HEAD"))
            Files.writeString(repository.resolve("untracked.txt"), "keep me")

            // WHEN
            val safety = (dataSource.createRebaseBackup(pullRequestId = 7) as GitViewResult.Success<RebaseBackupResult.Created>).value
            dataSource.resetHard(commitHash = backup.headSha)
            dataSource.applyStashCommit(
                commitHash = requireNotNull(backup.wipRef).let { ref ->
                    (dataSource.resolveRebaseBackupRef(ref = ref) as GitViewResult.Success).value
                }
            )

            // THEN
            val head = git(directory = repository, args = listOf("rev-parse", "HEAD"))
            val status = git(directory = repository, args = listOf("status", "--porcelain"))
            val backups = (dataSource.loadRebaseBackups() as GitViewResult.Success<List<RebaseBackupEntry>>).value
            assertSoftly {
                head shouldBe c1
                safety.headSha shouldBe c2
                safety.wipRef shouldBe null
                Files.readString(repository.resolve("a.txt")) shouldBe "dirty"
                status.contains("M a.txt") shouldBe true
                Files.readString(repository.resolve("untracked.txt")) shouldBe "keep me"
                backups.map { it.headHash } shouldContain c2
            }
        }
    }

    private fun commit(file: String, text: String, message: String, date: String) {
        Files.writeString(repository.resolve(file), text)
        git(directory = repository, args = listOf("add", file))
        git(
            directory = repository,
            args = listOf("commit", "-m", message),
            environment = mapOf(
                "GIT_AUTHOR_NAME" to "Test User",
                "GIT_AUTHOR_EMAIL" to "test@example.com",
                "GIT_AUTHOR_DATE" to date,
                "GIT_COMMITTER_NAME" to "Test User",
                "GIT_COMMITTER_EMAIL" to "test@example.com",
                "GIT_COMMITTER_DATE" to date
            )
        )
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
            val finished = process.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            return GitCommandResult(
                success = finished && process.exitValue() == 0,
                combinedOutput = stdout,
                exitCode = if (finished) process.exitValue() else -1
            )
        }
    }
}