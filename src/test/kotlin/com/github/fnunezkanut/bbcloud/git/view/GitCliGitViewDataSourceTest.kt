package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class GitCliGitViewDataSourceTest {
    private val root = Path.of("/repo")

    private class RecordingWriteRunner(private val success: Boolean = true, results: List<GitCommandResult> = emptyList()) : GitCommandRunner {
        val calls = mutableListOf<Pair<GitCommand, List<String>>>()
        val remoteUrls = mutableListOf<String?>()
        val backgroundModes = mutableListOf<Boolean>()
        val workingDirectories = mutableListOf<Path>()
        private val scripted = ArrayDeque(results)

        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            calls += command to parameters
            remoteUrls += remoteUrl
            backgroundModes += background
            workingDirectories.add(workingDir)
            return scripted.removeFirstOrNull() ?: GitCommandResult(success = success, combinedOutput = "$ git\nfatal: boom")
        }
    }

    private fun processOutput(exitCode: Int, stderr: String, stdout: String = ""): GitProcessOutput {
        return GitProcessOutput(exitCode = exitCode, stdout = stdout.toByteArray(), stderr = stderr, timedOut = false)
    }

    private fun dataSource(
        processRunner: GitViewProcessRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "") },
        writeRunner: GitCommandRunner = RecordingWriteRunner()
    ): GitCliGitViewDataSource {
        return GitCliGitViewDataSource(
            project = null,
            root = root,
            processRunner = processRunner,
            writeRunner = writeRunner,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @Nested
    inner class CommitAuthorSettings {
        private fun authorProcessRunner(localOutput: GitProcessOutput): GitViewProcessRunner {
            return GitViewProcessRunner { _, arguments ->
                when (arguments) {
                    listOf("config", "--get", "user.name") -> {
                        processOutput(exitCode = 0, stderr = "", stdout = "Jane Doe\n")
                    }
                    listOf("config", "--get", "user.email") -> {
                        processOutput(exitCode = 0, stderr = "", stdout = "jane@example.com\n")
                    }
                    else -> {
                        localOutput
                    }
                }
            }
        }

        @Test
        fun `loadCommitAuthor - should flag a repository override when local config sets the identity`() {
            // GIVEN
            val processRunner = authorProcessRunner(
                localOutput = processOutput(exitCode = 0, stderr = "", stdout = "user.email work@example.com\n")
            )

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthor() }

            // THEN
            result shouldBe GitViewResult.Success(
                value = GitCommitAuthor(name = "Jane Doe", email = "jane@example.com", repositoryOverride = true)
            )
        }

        @Test
        fun `loadCommitAuthor - should not flag an override when local config has no identity`() {
            // GIVEN
            val processRunner = authorProcessRunner(localOutput = processOutput(exitCode = 1, stderr = ""))

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthor() }

            // THEN
            result shouldBe GitViewResult.Success(
                value = GitCommitAuthor(name = "Jane Doe", email = "jane@example.com", repositoryOverride = false)
            )
        }

        @Test
        fun `loadCommitAuthor - should keep the author when the local read fails`() {
            // GIVEN
            val processRunner = authorProcessRunner(localOutput = processOutput(exitCode = 128, stderr = "boom"))

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthor() }

            // THEN
            result shouldBe GitViewResult.Success(
                value = GitCommitAuthor(name = "Jane Doe", email = "jane@example.com", repositoryOverride = false)
            )
        }

        @Test
        fun `loadCommitAuthorSettings - should split local and inherited values from show-scope output`() {
            // GIVEN
            val output = "global\tuser.name Jane Doe\nglobal\tuser.email jane@example.com\n" +
                "local\tuser.email work@example.com\n"
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "", stdout = output) }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthorSettings() }

            // THEN
            result shouldBe GitViewResult.Success(
                value = GitCommitAuthorSettings(
                    repositoryName = null,
                    repositoryEmail = "work@example.com",
                    inheritedName = "Jane Doe",
                    inheritedEmail = "jane@example.com"
                )
            )
        }

        @Test
        fun `loadCommitAuthorSettings - should fall back to per-scope reads when show-scope is unsupported`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                when {
                    "--show-scope" in arguments -> {
                        processOutput(exitCode = 129, stderr = "unknown option")
                    }
                    "--local" in arguments && arguments.last() == "user.name" -> {
                        processOutput(exitCode = 1, stderr = "")
                    }
                    "--local" in arguments -> {
                        processOutput(exitCode = 0, stderr = "", stdout = "work@example.com\n")
                    }
                    "--global" in arguments && arguments.last() == "user.name" -> {
                        processOutput(exitCode = 0, stderr = "", stdout = "Jane Doe\n")
                    }
                    else -> {
                        processOutput(exitCode = 1, stderr = "")
                    }
                }
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthorSettings() }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = GitCommitAuthorSettings(
                        repositoryName = null,
                        repositoryEmail = "work@example.com",
                        inheritedName = "Jane Doe",
                        inheritedEmail = ""
                    )
                )
                calls.filter { arguments -> "--global" in arguments }.forEach { arguments ->
                    arguments shouldContain "--includes"
                }
            }
        }

        @Test
        fun `loadCommitAuthorSettings - should return empty settings when no identity is configured`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 1, stderr = "") }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthorSettings() }

            // THEN
            result shouldBe GitViewResult.Success(
                value = GitCommitAuthorSettings(
                    repositoryName = null,
                    repositoryEmail = null,
                    inheritedName = "",
                    inheritedEmail = ""
                )
            )
        }

        @Test
        fun `setRepositoryCommitAuthor - should replace both local keys`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).setRepositoryCommitAuthor(
                    name = " Jane Doe ",
                    email = " jane@example.com "
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.CONFIG to listOf("--local", "--replace-all", "user.name", "Jane Doe"),
                    GitCommand.CONFIG to listOf("--local", "--replace-all", "user.email", "jane@example.com")
                )
            }
        }

        @Test
        fun `setRepositoryCommitAuthor - should stop after the first failure`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(success = false)

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).setRepositoryCommitAuthor(
                    name = "Jane Doe",
                    email = "jane@example.com"
                )
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: boom")
            writeRunner.calls shouldHaveSize 1
        }

        @Test
        fun `setRepositoryCommitAuthor - should reject values with line breaks without running git`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).setRepositoryCommitAuthor(
                    name = "Jane\nDoe",
                    email = "jane@example.com"
                )
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "Invalid name or email")
            writeRunner.calls.shouldBeEmpty()
        }

        @Test
        fun `clearRepositoryCommitAuthor - should unset both local keys and treat a missing key as success`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(success = false, combinedOutput = "", exitCode = 5),
                    GitCommandResult(success = false, combinedOutput = "", exitCode = 5)
                )
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).clearRepositoryCommitAuthor() }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.CONFIG to listOf("--local", "--unset-all", "user.name"),
                    GitCommand.CONFIG to listOf("--local", "--unset-all", "user.email")
                )
            }
        }

        @Test
        fun `clearRepositoryCommitAuthor - should fail on other exit codes`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(GitCommandResult(success = false, combinedOutput = "fatal: locked", exitCode = 128))
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).clearRepositoryCommitAuthor() }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: locked")
            writeRunner.calls shouldHaveSize 1
        }
    }

    @Nested
    inner class StagedChanges {
        private fun stagedRunner(calls: MutableList<List<String>>, names: GitProcessOutput, diff: GitProcessOutput): GitViewProcessRunner {
            return GitViewProcessRunner { _, arguments ->
                calls += arguments
                if (arguments.contains("--name-status")) {
                    names
                } else {
                    diff
                }
            }
        }

        @Test
        fun `loadStagedChanges - should run the name-status and diff commands in order`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val runner = stagedRunner(
                calls = calls,
                names = processOutput(exitCode = 0, stderr = "", stdout = "M\ta.txt\n"),
                diff = processOutput(exitCode = 0, stderr = "", stdout = "diff --git a/a.txt b/a.txt\n")
            )

            // WHEN
            val result = runBlocking { dataSource(processRunner = runner).loadStagedChanges(maxDiffBytes = 1024) }

            // THEN
            assertSoftly {
                calls shouldContainExactly listOf(
                    GitCliGitViewDataSource.stagedNameStatusArguments(),
                    GitCliGitViewDataSource.stagedDiffArguments()
                )
                result shouldBe GitViewResult.Success(
                    value = GitStagedChanges(files = "M\ta.txt\n", diff = "diff --git a/a.txt b/a.txt\n", diffTruncated = false)
                )
            }
        }

        @Test
        fun `loadStagedChanges - should fail when the name-status run fails`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val runner = stagedRunner(
                calls = calls,
                names = processOutput(exitCode = 128, stderr = "fatal: boom"),
                diff = processOutput(exitCode = 0, stderr = "")
            )

            // WHEN
            val result = runBlocking { dataSource(processRunner = runner).loadStagedChanges(maxDiffBytes = 1024) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "fatal: boom")
                calls shouldHaveSize 1
            }
        }

        @Test
        fun `loadStagedChanges - should cut a large diff at the last newline`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val runner = stagedRunner(
                calls = calls,
                names = processOutput(exitCode = 0, stderr = "", stdout = "M\ta\n"),
                diff = processOutput(exitCode = 0, stderr = "", stdout = "line1\nline2\nline3\n")
            )

            // WHEN
            val result = runBlocking { dataSource(processRunner = runner).loadStagedChanges(maxDiffBytes = 14) }

            // THEN
            result shouldBe GitViewResult.Success(value = GitStagedChanges(files = "M\ta\n", diff = "line1\nline2\n", diffTruncated = true))
        }

        @Test
        fun `truncateAtLine - should return a small diff whole`() {
            // GIVEN
            val bytes = "one\ntwo\n".toByteArray()

            // WHEN
            val result = GitCliGitViewDataSource.truncateAtLine(bytes = bytes, maxBytes = bytes.size)

            // THEN
            result shouldBe Pair("one\ntwo\n", false)
        }

        @Test
        fun `truncateAtLine - should not split a multi-byte character at the cut point`() {
            // GIVEN
            val bytes = "ab\n\u00e9\u00e9\n".toByteArray(Charsets.UTF_8)

            // WHEN
            val result = GitCliGitViewDataSource.truncateAtLine(bytes = bytes, maxBytes = 4)

            // THEN
            result shouldBe Pair("ab\n", true)
        }
    }

    @Nested
    inner class CommitDetail {
        private val hash = "2cbe2bae9131bbf0c84e1c4af621c73ecff230db"

        @Test
        fun `commit detail arguments - should read the message and the first-parent files`() {
            // WHEN
            val message = GitCliGitViewDataSource.commitMessageArguments(hash = hash)
            val files = GitCliGitViewDataSource.commitFilesArguments(hash = hash)

            // THEN
            assertSoftly {
                message shouldContainExactly listOf("show", "-s", "--encoding=UTF-8", "--format=%B", hash, "--")
                files shouldContainExactly listOf(
                    "show",
                    "--format=",
                    "--name-status",
                    "-z",
                    "-M",
                    "--diff-merges=first-parent",
                    "--no-color",
                    hash,
                    "--"
                )
            }
        }

        @Test
        fun `loadCommitDetail - should combine the message and the files`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, arguments ->
                val text = if ("--name-status" in arguments) "M\u0000a.kt\u0000A\u0000b.kt\u0000" else "Subject\n\nBody\n\n"
                GitProcessOutput(exitCode = 0, stdout = text.toByteArray(), stderr = "", timedOut = false)
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitDetail(hash = hash) }

            // THEN
            result shouldBe GitViewResult.Success(
                value = GitCommitDetail(
                    message = "Subject\n\nBody",
                    files = listOf(
                        GitCommitFile(path = "a.kt", originalPath = null, status = GitCommitFileStatus.MODIFIED),
                        GitCommitFile(path = "b.kt", originalPath = null, status = GitCommitFileStatus.ADDED)
                    )
                )
            )
        }

        @Test
        fun `loadCommitDetail - should fail when the files read fails`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, arguments ->
                if ("--name-status" in arguments) {
                    processOutput(exitCode = 128, stderr = "fatal: bad object\n")
                } else {
                    processOutput(exitCode = 0, stderr = "")
                }
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitDetail(hash = hash) }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: bad object")
        }

        @Test
        fun `loadCommitDetail - should fail without running git for an invalid hash`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val results = listOf("--output=x", "abc;rm", "", "xyz1234").map { invalid ->
                runBlocking { dataSource(processRunner = processRunner).loadCommitDetail(hash = invalid) }
            }

            // THEN
            assertSoftly {
                results.all { result -> result is GitViewResult.Failure } shouldBe true
                calls shouldHaveSize 0
            }
        }
    }

    @Nested
    inner class FetchRemote {
        @Test
        fun `fetchRemote - should do nothing when the repository has no remote`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "", stdout = "") }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner, writeRunner = writeRunner).fetchRemote() }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `fetchRemote - should fail without fetching when remotes cannot be listed`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val processRunner = GitViewProcessRunner { _, _ ->
                processOutput(exitCode = 128, stderr = "fatal: not a git repository")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner, writeRunner = writeRunner).fetchRemote() }

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<GitViewResult.Failure>()
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `fetchRemote - should prefer origin and run an unattended pruned fetch`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val processRunner = GitViewProcessRunner { _, _ ->
                processOutput(exitCode = 0, stderr = "", stdout = "upstream\norigin\n")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner, writeRunner = writeRunner).fetchRemote() }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.FETCH to listOf("--prune", "--", "origin"))
                writeRunner.remoteUrls shouldContainExactly listOf(null)
                writeRunner.backgroundModes shouldContainExactly listOf(true)
                writeRunner.workingDirectories shouldContainExactly listOf(root)
            }
        }

        @Test
        fun `fetchRemote - should use the first remote when origin is absent`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val processRunner = GitViewProcessRunner { _, _ ->
                processOutput(exitCode = 0, stderr = "", stdout = "upstream\nfork\n")
            }

            // WHEN
            runBlocking { dataSource(processRunner = processRunner, writeRunner = writeRunner).fetchRemote() }

            // THEN
            writeRunner.calls shouldContainExactly listOf(GitCommand.FETCH to listOf("--prune", "--", "upstream"))
        }

        @Test
        fun `fetchRemote - should reject an option-like remote name without running git`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val processRunner = GitViewProcessRunner { _, _ ->
                processOutput(exitCode = 0, stderr = "", stdout = "--upload-pack=evil\n")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner, writeRunner = writeRunner).fetchRemote() }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Background fetch failed")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `fetchRemote - should map a git failure to a non-sensitive message`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(success = false)
            val processRunner = GitViewProcessRunner { _, _ ->
                processOutput(exitCode = 0, stderr = "", stdout = "origin\n")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner, writeRunner = writeRunner).fetchRemote() }

            // THEN
            result shouldBe GitViewResult.Failure(message = "Background fetch failed")
        }
    }

    @Nested
    inner class FirstParentHistory {
        @Test
        fun `firstParentHistoryArguments - should list first-parent history of the refs and end with a double dash`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.firstParentHistoryArguments(
                refNames = listOf("refs/heads/main", "refs/remotes/origin/main"),
                limit = 10_000
            )

            // THEN
            arguments shouldContainExactly listOf(
                "rev-list",
                "--first-parent",
                "--max-count=10000",
                "refs/heads/main",
                "refs/remotes/origin/main",
                "--"
            )
        }

        @Test
        fun `loadFirstParentHistory - should parse the hashes into a set`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ ->
                GitProcessOutput(exitCode = 0, stdout = "aaa\nbbb\n".toByteArray(), stderr = "", timedOut = false)
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadFirstParentHistory(refNames = listOf("refs/heads/main"), limit = 10)
            }

            // THEN
            result shouldBe GitViewResult.Success(value = setOf("aaa", "bbb"))
        }

        @Test
        fun `loadFirstParentHistory - should return an empty set without running git when there are no refs`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadFirstParentHistory(refNames = emptyList(), limit = 10) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = emptySet<String>())
                calls shouldHaveSize 0
            }
        }

        @Test
        fun `loadFirstParentHistory - should fail when git fails`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad revision\n") }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadFirstParentHistory(refNames = listOf("refs/heads/main"), limit = 10)
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: bad revision")
        }
    }

    @Nested
    inner class MainBranchMerges {
        @Test
        fun `firstParentMergeCountArguments - should count first-parent merges of the ref in the day window`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.firstParentMergeCountArguments(
                refName = "refs/remotes/origin/main",
                sinceDays = 365
            )

            // THEN
            arguments shouldContainExactly listOf(
                "rev-list",
                "--count",
                "--first-parent",
                "--merges",
                "--since=365.days.ago",
                "refs/remotes/origin/main",
                "--"
            )
        }

        @Test
        fun `loadFirstParentMergeCount - should parse the count`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "", stdout = "12\n") }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadFirstParentMergeCount(
                    refName = "refs/remotes/origin/main",
                    sinceDays = 365
                )
            }

            // THEN
            result shouldBe GitViewResult.Success(value = 12)
        }

        @Test
        fun `loadFirstParentMergeCount - should fail on a non-number`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "", stdout = "many\n") }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadFirstParentMergeCount(
                    refName = "refs/remotes/origin/main",
                    sinceDays = 365
                )
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "git rev-list returned no merge count")
        }

        @Test
        fun `loadFirstParentMergeCount - should fail when git fails`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad revision\n") }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadFirstParentMergeCount(
                    refName = "refs/remotes/origin/main",
                    sinceDays = 365
                )
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: bad revision")
        }

        @Test
        fun `loadFirstParentMergeCount - should fail without running git for an invalid ref`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "", stdout = "1\n")
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadFirstParentMergeCount(refName = "-x", sinceDays = 365)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid revision")
                calls shouldHaveSize 0
            }
        }

        @Test
        fun `mergeBaseArguments - should list both refs and end with a double dash`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.mergeBaseArguments(first = "aaa", second = "bbb")

            // THEN
            arguments shouldContainExactly listOf("merge-base", "aaa", "bbb", "--")
        }

        @Test
        fun `loadMergeBase - should return the trimmed hash`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ ->
                processOutput(exitCode = 0, stderr = "", stdout = "abc123\n")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadMergeBase(first = "aaa", second = "bbb") }

            // THEN
            result shouldBe GitViewResult.Success(value = "abc123")
        }

        @Test
        fun `loadMergeBase - should return null when the histories have no common ancestor`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 1, stderr = "") }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadMergeBase(first = "aaa", second = "bbb") }

            // THEN
            result shouldBe GitViewResult.Success(value = null)
        }

        @Test
        fun `loadMergeBase - should fail on another exit code`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad revision\n") }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadMergeBase(first = "aaa", second = "bbb") }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: bad revision")
        }

        @Test
        fun `loadMergeBase - should fail on a timeout`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ ->
                GitProcessOutput(exitCode = 1, stdout = ByteArray(0), stderr = "", timedOut = true)
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadMergeBase(first = "aaa", second = "bbb") }

            // THEN
            result shouldBe GitViewResult.Failure(message = "git merge-base timed out")
        }

        @Test
        fun `loadMergeBase - should fail without running git for an invalid ref`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "", stdout = "abc123\n")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadMergeBase(first = "aaa", second = "-x") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid revision")
                calls shouldHaveSize 0
            }
        }
    }

    @Nested
    inner class RemoteOnlyCommits {
        @Test
        fun `remoteOnlyArguments - should list remote branch commits that no local branch contains`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.remoteOnlyArguments(limit = 10_000)

            // THEN
            arguments shouldContainExactly listOf("rev-list", "--max-count=10000", "--remotes", "--not", "--branches", "--")
        }

        @Test
        fun `loadRemoteOnlyHashes - should parse the hashes into a set`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                GitProcessOutput(exitCode = 0, stdout = "aaa\nbbb\n".toByteArray(), stderr = "", timedOut = false)
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadRemoteOnlyHashes(remoteNames = listOf("origin"), limit = 10)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = setOf("aaa", "bbb"))
                calls shouldContainExactly listOf(GitCliGitViewDataSource.remoteOnlyArguments(limit = 10))
            }
        }

        @Test
        fun `loadRemoteOnlyHashes - should return an empty set without running git when there is no remote`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadRemoteOnlyHashes(remoteNames = emptyList(), limit = 10) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = emptySet<String>())
                calls shouldHaveSize 0
            }
        }

        @Test
        fun `loadRemoteOnlyHashes - should fail when git fails`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad revision\n") }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadRemoteOnlyHashes(remoteNames = listOf("origin"), limit = 10)
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: bad revision")
        }
    }

    @Nested
    inner class UnpushedCommits {
        @Test
        fun `unpushedArguments - should list local branch commits that no remote branch contains`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.unpushedArguments(limit = 10_000)

            // THEN
            arguments shouldContainExactly listOf("rev-list", "--max-count=10000", "--branches", "--not", "--remotes", "--")
        }

        @Test
        fun `loadUnpushedHashes - should parse the hashes into a set`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                GitProcessOutput(exitCode = 0, stdout = "aaa\nbbb\n".toByteArray(), stderr = "", timedOut = false)
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadUnpushedHashes(remoteNames = listOf("origin"), limit = 10)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = setOf("aaa", "bbb"))
                calls shouldContainExactly listOf(GitCliGitViewDataSource.unpushedArguments(limit = 10))
            }
        }

        @Test
        fun `loadUnpushedHashes - should return an empty set without running git when there is no remote`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadUnpushedHashes(remoteNames = emptyList(), limit = 10) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = emptySet<String>())
                calls shouldHaveSize 0
            }
        }

        @Test
        fun `loadUnpushedHashes - should fail when git fails`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad revision\n") }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadUnpushedHashes(remoteNames = listOf("origin"), limit = 10)
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: bad revision")
        }
    }

    @Nested
    inner class LogArguments {
        @Test
        fun `logArguments - should list local and remote branches, tags and HEAD with remotes`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(
                scope = HistoryScope(includeRemotes = true),
                order = HistoryOrder.DATE,
                limit = 500,
                skip = 0
            )

            // THEN
            assertSoftly {
                arguments.take(7) shouldContainExactly listOf(
                    "log",
                    "--ignore-missing",
                    "--branches",
                    "--remotes",
                    "--tags",
                    "HEAD",
                    "--date-order"
                )
                arguments.contains("--all") shouldBe false
                arguments.none { argument -> argument.startsWith("--exclude") } shouldBe true
            }
        }

        @Test
        fun `logArguments - should list local branches, tags and HEAD without remotes`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(
                scope = HistoryScope(includeRemotes = false),
                order = HistoryOrder.DATE,
                limit = 500,
                skip = 1000
            )

            // THEN
            assertSoftly {
                arguments.take(6) shouldContainExactly listOf(
                    "log",
                    "--ignore-missing",
                    "--branches",
                    "--tags",
                    "HEAD",
                    "--date-order"
                )
                arguments.contains("--topo-order") shouldBe false
                arguments.contains("--remotes") shouldBe false
                arguments.contains("--skip=1000") shouldBe true
                arguments.contains("--max-count=500") shouldBe true
            }
        }

        @Test
        fun `logArguments - should use topo order for ancestor ordering`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(
                scope = HistoryScope(includeRemotes = false),
                order = HistoryOrder.ANCESTOR,
                limit = 500,
                skip = 0
            )

            // THEN
            assertSoftly {
                arguments.take(6) shouldContainExactly listOf(
                    "log",
                    "--ignore-missing",
                    "--branches",
                    "--tags",
                    "HEAD",
                    "--topo-order"
                )
                arguments.contains("--date-order") shouldBe false
            }
        }

        @Test
        fun `logArguments - should use topo order for ancestor ordering with remotes`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(
                scope = HistoryScope(includeRemotes = true),
                order = HistoryOrder.ANCESTOR,
                limit = 500,
                skip = 0
            )

            // THEN
            arguments.take(7) shouldContainExactly listOf(
                "log",
                "--ignore-missing",
                "--branches",
                "--remotes",
                "--tags",
                "HEAD",
                "--topo-order"
            )
        }
    }

    @Test
    fun `unstage - should use rm cached in an initial repository and restore staged otherwise`() {
        // GIVEN
        val writeRunner = RecordingWriteRunner()
        val source = dataSource(writeRunner = writeRunner)

        // WHEN
        runBlocking {
            source.unstage(paths = listOf("a.txt"), isInitialRepository = true)
            source.unstage(paths = listOf("b.txt"), isInitialRepository = false)
        }

        // THEN
        writeRunner.calls shouldContainExactly listOf(
            GitCommand.RM to listOf("--cached", "-r", "-q", "--", "a.txt"),
            GitCommand.RESTORE to listOf("--staged", "--", "b.txt")
        )
    }

    @Test
    fun `stage - should split large path lists into chunks`() {
        // GIVEN
        val writeRunner = RecordingWriteRunner()
        val paths = (1..450).map { index -> "file$index.txt" }

        // WHEN
        runBlocking { dataSource(writeRunner = writeRunner).stage(paths = paths) }

        // THEN
        assertSoftly {
            writeRunner.calls shouldHaveSize 3
            writeRunner.calls.map { (_, parameters) -> parameters.size - 2 } shouldContainExactly listOf(200, 200, 50)
            writeRunner.calls.first().second.take(2) shouldContainExactly listOf("-A", "--")
        }
    }

    @Test
    fun `stage - should return the last git output line on failure`() {
        // WHEN
        val result = runBlocking { dataSource(writeRunner = RecordingWriteRunner(success = false)).stage(paths = listOf("a")) }

        // THEN
        result shouldBe GitViewResult.Failure(message = "fatal: boom")
    }

    @Nested
    inner class DiscardChanges {
        @Test
        fun `discardChanges - should run restore from HEAD on index and work tree`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).discardChanges(paths = listOf("a.txt")) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.RESTORE to listOf("--source=HEAD", "--staged", "--worktree", "--", "a.txt")
                )
            }
        }

        @Test
        fun `discardChanges - should split large path lists into chunks`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val paths = (1..450).map { index -> "file$index.txt" }

            // WHEN
            runBlocking { dataSource(writeRunner = writeRunner).discardChanges(paths = paths) }

            // THEN
            assertSoftly {
                writeRunner.calls shouldHaveSize 3
                writeRunner.calls.map { (_, parameters) -> parameters.size - 4 } shouldContainExactly listOf(200, 200, 50)
                writeRunner.calls.first().second.take(4) shouldContainExactly
                    listOf("--source=HEAD", "--staged", "--worktree", "--")
            }
        }

        @Test
        fun `discardChanges - should do nothing for an empty list`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).discardChanges(paths = emptyList()) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class PathsInRevision {
        @Test
        fun `lsTreeArguments - should put the paths after a double dash`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.lsTreeArguments(
                revision = "HEAD",
                paths = listOf("a.txt", "-b.txt")
            )

            // THEN
            arguments shouldContainExactly listOf(
                "ls-tree",
                "-r",
                "-z",
                "--name-only",
                "HEAD",
                "--",
                "a.txt",
                "-b.txt"
            )
        }

        @Test
        fun `loadPathsInRevision - should return an empty set without running git for no paths`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadPathsInRevision(revision = "HEAD", paths = emptyList())
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = emptySet<String>())
                calls shouldHaveSize 0
            }
        }

        @Test
        fun `loadPathsInRevision - should fail without running git for an option-like revision`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner)
                    .loadPathsInRevision(revision = "--output=x", paths = listOf("a.txt"))
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid revision")
                calls shouldHaveSize 0
            }
        }

        @Test
        fun `loadPathsInRevision - should split NUL separated output into existing paths`() {
            // GIVEN
            val calls = mutableListOf<List<String>>()
            val processRunner = GitViewProcessRunner { _, arguments ->
                calls += arguments
                processOutput(exitCode = 0, stderr = "", stdout = "a.txt\u0000dir/b.txt\u0000")
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).loadPathsInRevision(
                    revision = "HEAD",
                    paths = listOf("a.txt", "dir/b.txt", "missing.txt")
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = setOf("a.txt", "dir/b.txt"))
                calls shouldContainExactly listOf(
                    GitCliGitViewDataSource.lsTreeArguments(
                        revision = "HEAD",
                        paths = listOf("a.txt", "dir/b.txt", "missing.txt")
                    )
                )
            }
        }
    }

    @Test
    fun `loadRemoteUrls - should run git remote -v and parse the urls`() {
        // GIVEN
        val calls = mutableListOf<List<String>>()
        val processRunner = GitViewProcessRunner { _, arguments ->
            calls += arguments
            val text = "origin\tgit@bitbucket.org:x/y.git (fetch)\norigin\tgit@bitbucket.org:x/y.git (push)\n"
            GitProcessOutput(exitCode = 0, stdout = text.toByteArray(), stderr = "", timedOut = false)
        }

        // WHEN
        val result = runBlocking { dataSource(processRunner = processRunner).loadRemoteUrls() }

        // THEN
        assertSoftly {
            result shouldBe GitViewResult.Success(value = mapOf("origin" to listOf("git@bitbucket.org:x/y.git")))
            calls shouldBe listOf(listOf("remote", "-v"))
        }
    }

    @Test
    fun `loadRemoteUrls - should fail when git fails`() {
        // GIVEN
        val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad config\n") }

        // WHEN
        val result = runBlocking { dataSource(processRunner = processRunner).loadRemoteUrls() }

        // THEN
        result shouldBe GitViewResult.Failure(message = "fatal: bad config")
    }

    @Test
    fun `loadStatus - should report the stderr line when git fails`() {
        // GIVEN
        val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 1, stderr = "warning\nfatal: not a git repository\n") }

        // WHEN
        val result = runBlocking { dataSource(processRunner = processRunner).loadStatus() }

        // THEN
        result shouldBe GitViewResult.Failure(message = "fatal: not a git repository")
    }

    @Test
    fun `pruneWorktrees - should run git worktree prune`() {
        // GIVEN
        val writeRunner = RecordingWriteRunner()

        // WHEN
        val result = runBlocking { dataSource(writeRunner = writeRunner).pruneWorktrees() }

        // THEN
        assertSoftly {
            result shouldBe GitViewResult.Success(value = Unit)
            writeRunner.calls shouldContainExactly listOf(GitCommand.WORKTREE to listOf("prune"))
        }
    }

    @Nested
    inner class CommitAndPush {
        @Test
        fun `commitArguments - should read the message from the file and keep it verbatim`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.commitArguments(messageFile = Path.of("/tmp/message.txt"))

            // THEN
            arguments shouldContainExactly listOf("--cleanup=whitespace", "-F", Path.of("/tmp/message.txt").toString())
        }

        @Test
        fun `pushArguments - should push HEAD to the named branch`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.pushArguments(remote = "origin", branch = "feature/x", setUpstream = false)

            // THEN
            arguments shouldContainExactly listOf("origin", "HEAD:refs/heads/feature/x")
        }

        @Test
        fun `pushArguments - should set the upstream when requested`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.pushArguments(remote = "origin", branch = "main", setUpstream = true)

            // THEN
            arguments shouldContainExactly listOf("--set-upstream", "origin", "HEAD:refs/heads/main")
        }

        @Test
        fun `commit - should run git commit through the write runner and delete the message file`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).commit(message = "- subject\n\n# body") }

            // THEN
            val messageFile = Path.of(writeRunner.calls.single().second[2])
            assertSoftly {
                result shouldBe GitViewResult.Success(value = 0)
                writeRunner.calls.single().first shouldBe GitCommand.COMMIT
                Files.exists(messageFile) shouldBe false
            }
        }

        @Test
        fun `commit - should return the number of files in the new commit`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, arguments ->
                if ("--name-status" in arguments) {
                    processOutput(exitCode = 0, stderr = "", stdout = "M\u0000a.kt\u0000A\u0000b.kt\u0000")
                } else {
                    processOutput(exitCode = 0, stderr = "")
                }
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).commit(message = "m") }

            // THEN
            result shouldBe GitViewResult.Success(value = 2)
        }

        @Test
        fun `commit - should report zero files when the count read fails`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 128, stderr = "fatal: bad object") }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).commit(message = "m") }

            // THEN
            result shouldBe GitViewResult.Success(value = 0)
        }

        @Test
        fun `commit - should return the last output line on failure`() {
            // WHEN
            val result = runBlocking { dataSource(writeRunner = RecordingWriteRunner(success = false)).commit(message = "m") }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: boom")
        }

        @Test
        fun `loadCommitAuthor - should return blank parts when the config keys are missing`() {
            // GIVEN
            val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 1, stderr = "") }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadCommitAuthor() }

            // THEN
            result shouldBe GitViewResult.Success(value = GitCommitAuthor(name = "", email = ""))
        }
    }

    @Nested
    inner class Pull {
        @Test
        fun `pullArguments - should pass the remote and branch without a merge or rebase option`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.pullArguments(remote = "origin", branch = "feature/foo")

            // THEN
            arguments shouldContainExactly listOf("--no-edit", "origin", "feature/foo")
        }

        @Test
        fun `pullArguments - should reject option-like or blank names`() {
            // WHEN
            val option = GitCliGitViewDataSource.pullArguments(remote = "origin", branch = "-x")
            val blank = GitCliGitViewDataSource.pullArguments(remote = " ", branch = "test")

            // THEN
            assertSoftly {
                option shouldBe null
                blank shouldBe null
            }
        }

        @Test
        fun `isAlreadyUpToDate - should recognize merge, old and rebase messages`() {
            // WHEN
            val merge = GitCliGitViewDataSource.isAlreadyUpToDate(output = "Already up to date.")
            val old = GitCliGitViewDataSource.isAlreadyUpToDate(output = "Already up-to-date!")
            val rebase = GitCliGitViewDataSource.isAlreadyUpToDate(output = "Current branch test is up to date.")
            val changed = GitCliGitViewDataSource.isAlreadyUpToDate(output = "Updating 1234..5678\nFast-forward")

            // THEN
            assertSoftly {
                merge shouldBe true
                old shouldBe true
                rebase shouldBe true
                changed shouldBe false
            }
        }

        @Test
        fun `pull - should run git pull through the write runner and report up to date`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(GitCommandResult(success = true, combinedOutput = "From example\nAlready up to date."))
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).pull(remote = "origin", branch = "test") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = GitPullOutcome(upToDate = true))
                writeRunner.calls shouldContainExactly listOf(GitCommand.PULL to listOf("--no-edit", "origin", "test"))
                writeRunner.backgroundModes shouldContainExactly listOf(false)
                writeRunner.workingDirectories shouldContainExactly listOf(root)
            }
        }

        @Test
        fun `pull - should report when the branch had changes to integrate`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(GitCommandResult(success = true, combinedOutput = "Updating 1234..5678\nFast-forward"))
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).pull(remote = "origin", branch = "test") }

            // THEN
            result shouldBe GitViewResult.Success(value = GitPullOutcome(upToDate = false))
        }

        @Test
        fun `pull - should fail without running git for an option-like branch`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).pull(remote = "origin", branch = "-x") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid branch name")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `pull - should return the last output line on failure`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(success = false)

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).pull(remote = "origin", branch = "test") }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: boom")
        }
    }

    @Nested
    inner class PushBranches {
        private val remoteVerbose = "origin\thttps://fetch.example.com/repo.git (fetch)\n" +
            "origin\thttps://push.example.com/repo.git (push)\n"

        private fun remoteProcess(output: String = remoteVerbose): GitViewProcessRunner {
            return GitViewProcessRunner { _, arguments ->
                if (arguments == listOf("remote", "-v")) {
                    processOutput(exitCode = 0, stderr = "", stdout = output)
                } else {
                    processOutput(exitCode = 0, stderr = "")
                }
            }
        }

        @Test
        fun `push arguments - should build one porcelain refspec push`() {
            // GIVEN
            val branches = listOf(
                GitPushBranch(local = "feature/x", remoteBranch = "feature/y", setUpstream = true),
                GitPushBranch(local = "main", remoteBranch = "main", setUpstream = false)
            )

            // WHEN
            val push = GitCliGitViewDataSource.pushBranchesArguments(remote = "origin", branches = branches)
            val track = GitCliGitViewDataSource.setUpstreamArguments(remote = "origin", branch = branches.first())
            val tags = GitCliGitViewDataSource.pushAllTagsArguments(remote = "origin")

            // THEN
            assertSoftly {
                push shouldContainExactly listOf(
                    "--porcelain",
                    "origin",
                    "refs/heads/feature/x:refs/heads/feature/y",
                    "refs/heads/main:refs/heads/main"
                )
                track shouldContainExactly listOf("--set-upstream-to=origin/feature/y", "feature/x")
                tags shouldContainExactly listOf("origin", "--tags")
            }
        }

        @Test
        fun `pushBranches - should do nothing for an empty request`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner)
                    .pushBranches(remote = "origin", branches = emptyList(), pushAllTags = false)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = GitPushOutcome(refs = emptyList(), trackingFailures = emptyList(), tagsPushed = null)
                )
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `pushBranches - should push once, set accepted tracking, then push tags`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(
                        success = true,
                        combinedOutput = "*\trefs/heads/main:refs/heads/main\t[new branch]\n" +
                            "*\trefs/heads/topic:refs/heads/topic\t[new branch]\n"
                    )
                )
            )
            val branches = listOf(
                GitPushBranch(local = "main", remoteBranch = "main", setUpstream = true),
                GitPushBranch(local = "topic", remoteBranch = "topic", setUpstream = true)
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner)
                    .pushBranches(remote = "origin", branches = branches, pushAllTags = true)
            }

            // THEN
            val outcome = (result as GitViewResult.Success).value
            assertSoftly {
                outcome.refs shouldContainExactly listOf(
                    GitPushRefStatus(localBranch = "main", accepted = true, upToDate = false, summary = "[new branch]"),
                    GitPushRefStatus(localBranch = "topic", accepted = true, upToDate = false, summary = "[new branch]")
                )
                outcome.trackingFailures.shouldBeEmpty()
                outcome.tagsPushed shouldBe true
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.PUSH to GitCliGitViewDataSource.pushBranchesArguments(remote = "origin", branches = branches),
                    GitCommand.BRANCH to listOf("--set-upstream-to=origin/main", "main"),
                    GitCommand.BRANCH to listOf("--set-upstream-to=origin/topic", "topic"),
                    GitCommand.PUSH to listOf("origin", "--tags")
                )
                writeRunner.remoteUrls[0] shouldBe "https://push.example.com/repo.git"
                writeRunner.remoteUrls[1] shouldBe null
                writeRunner.remoteUrls[2] shouldBe null
                writeRunner.remoteUrls[3] shouldBe "https://push.example.com/repo.git"
            }
        }

        @Test
        fun `pushBranches - should keep accepted refs, report rejection, and still push tags`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(
                        success = false,
                        combinedOutput = "*\trefs/heads/main:refs/heads/main\t[new branch]\n" +
                            "!\trefs/heads/topic:refs/heads/topic\t[rejected] (non-fast-forward)\n"
                    )
                )
            )
            val branches = listOf(
                GitPushBranch(local = "main", remoteBranch = "main", setUpstream = true),
                GitPushBranch(local = "topic", remoteBranch = "topic", setUpstream = true)
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner)
                    .pushBranches(remote = "origin", branches = branches, pushAllTags = true)
            }

            // THEN
            val outcome = (result as GitViewResult.Success).value
            assertSoftly {
                outcome.refs.map { ref -> ref.localBranch to ref.accepted } shouldContainExactly listOf("main" to true, "topic" to false)
                outcome.tagsPushed shouldBe true
                writeRunner.calls.map { call -> call.first } shouldContainExactly listOf(GitCommand.PUSH, GitCommand.BRANCH, GitCommand.PUSH)
                writeRunner.calls[1].second shouldContainExactly listOf("--set-upstream-to=origin/main", "main")
                writeRunner.calls[2].second shouldContainExactly listOf("origin", "--tags")
            }
        }

        @Test
        fun `pushBranches - should report a tracking failure without failing the push`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(success = true, combinedOutput = "*\trefs/heads/topic:refs/heads/topic\t[new branch]\n"),
                    GitCommandResult(success = false, combinedOutput = "fatal: no upstream")
                )
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner).pushBranches(
                    remote = "origin",
                    branches = listOf(GitPushBranch(local = "topic", remoteBranch = "topic", setUpstream = true)),
                    pushAllTags = false
                )
            }

            // THEN
            val outcome = (result as GitViewResult.Success).value
            assertSoftly {
                outcome.trackingFailures shouldContainExactly listOf("topic")
                outcome.tagsPushed shouldBe null
                writeRunner.calls.map { call -> call.first } shouldContainExactly listOf(GitCommand.PUSH, GitCommand.BRANCH)
            }
        }

        @Test
        fun `pushBranches - should run only the tags push for a tags-only request`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner)
                    .pushBranches(remote = "origin", branches = emptyList(), pushAllTags = true)
            }

            // THEN
            assertSoftly {
                (result as GitViewResult.Success).value.tagsPushed shouldBe true
                writeRunner.calls shouldContainExactly listOf(GitCommand.PUSH to listOf("origin", "--tags"))
                writeRunner.remoteUrls.single() shouldBe "https://push.example.com/repo.git"
            }
        }

        @Test
        fun `pushBranches - should fail without per-ref output`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(GitCommandResult(success = false, combinedOutput = "$ git push\nfatal: boom"))
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner).pushBranches(
                    remote = "origin",
                    branches = listOf(GitPushBranch(local = "main", remoteBranch = "main", setUpstream = true)),
                    pushAllTags = true
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "fatal: boom")
                writeRunner.calls shouldHaveSize 1
            }
        }

        @Test
        fun `pushBranches - should reject invalid names without running git`() {
            // GIVEN
            var reads = 0
            val processRunner = GitViewProcessRunner { _, _ ->
                reads++
                processOutput(exitCode = 0, stderr = "")
            }
            val writeRunner = RecordingWriteRunner()
            val valid = GitPushBranch(local = "main", remoteBranch = "main", setUpstream = false)
            val invalidCalls = listOf(
                Triple("", listOf(valid), false),
                Triple("-x", listOf(valid), false),
                Triple("origin", listOf(valid.copy(local = "")), false),
                Triple("origin", listOf(valid.copy(local = "-x")), false),
                Triple("origin", listOf(valid.copy(remoteBranch = "")), false),
                Triple("origin", listOf(valid.copy(remoteBranch = "-x")), false)
            )

            // WHEN
            val results = invalidCalls.map { (remote, branches, tags) ->
                runBlocking {
                    dataSource(processRunner = processRunner, writeRunner = writeRunner)
                        .pushBranches(remote = remote, branches = branches, pushAllTags = tags)
                }
            }

            // THEN
            assertSoftly {
                results.forEach { result -> result shouldBe GitViewResult.Failure(message = "Invalid branch name") }
                writeRunner.calls.shouldBeEmpty()
                reads shouldBe 0
            }
        }
    }

    @Nested
    inner class RebaseBackups {
        @Test
        fun `stashApplyCommitArguments - should apply the backup commit`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.stashApplyCommitArguments(commitHash = "a".repeat(40))

            // THEN
            arguments shouldContainExactly listOf("apply", "a".repeat(40))
        }

        @Test
        fun `loadRebaseBackups - should list the backup namespace`() {
            // GIVEN
            var arguments: List<String>? = null
            val processRunner = GitViewProcessRunner { _, received ->
                arguments = received
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).loadRebaseBackups() }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = emptyList())
                arguments shouldContainExactly listOf(
                    "for-each-ref",
                    "--format=%(refname)%00%(objectname)",
                    "refs/diffy/backups/"
                )
            }
        }

        @Test
        fun `resolveRebaseBackupRef - should refuse a foreign ref without running git`() {
            // GIVEN
            var reads = 0
            val processRunner = GitViewProcessRunner { _, _ ->
                reads++
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner).resolveRebaseBackupRef(ref = "refs/heads/main")
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid rebase backup")
                reads shouldBe 0
            }
        }

        @Test
        fun `resetHard - should refuse an invalid hash without running git`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).resetHard(commitHash = "HEAD") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid rebase backup")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `resetHard - should run git reset hard on a valid hash`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).resetHard(commitHash = "a".repeat(40)) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.RESET to listOf("--hard", "a".repeat(40)))
            }
        }

        @Test
        fun `applyStashCommit - should refuse an invalid hash without running git`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).applyStashCommit(commitHash = "nope") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid rebase backup")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `createRebaseBackup - should refuse an invalid pull request id without running git`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).createRebaseBackup(pullRequestId = 0) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid rebase backup")
                writeRunner.calls.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class StashApply {
        @Test
        fun `stashApplyArguments and stashDropArguments - should name the subcommand and the selector`() {
            // WHEN
            val apply = GitCliGitViewDataSource.stashApplyArguments(selector = "stash@{2}")
            val drop = GitCliGitViewDataSource.stashDropArguments(selector = "stash@{2}")

            // THEN
            assertSoftly {
                apply shouldContainExactly listOf("apply", "stash@{2}")
                drop shouldContainExactly listOf("drop", "stash@{2}")
            }
        }

        @Test
        fun `stashResolveArguments - should verify the selector as a commit`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.stashResolveArguments(selector = "stash@{0}")

            // THEN
            arguments shouldContainExactly listOf("rev-parse", "--verify", "--quiet", "stash@{0}^{commit}")
        }

        @Test
        fun `isValidStashSelector - should accept stash@{N} only`() {
            // WHEN
            val valid = listOf("stash@{0}", "stash@{12}").map { value -> GitCliGitViewDataSource.isValidStashSelector(value = value) }
            val invalid = listOf("", "-p", "stash@{-1}", "stash@{0} --x", "refs/stash", "stash@{1.day.ago}")
                .map { value -> GitCliGitViewDataSource.isValidStashSelector(value = value) }

            // THEN
            assertSoftly {
                valid shouldContainExactly listOf(true, true)
                invalid shouldContainExactly List(size = 6) { false }
            }
        }

        @Test
        fun `applyStash and dropStash - should run git stash through the write runner`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(success = true)

            // WHEN
            val applied = runBlocking { dataSource(writeRunner = writeRunner).applyStash(selector = "stash@{1}") }
            val dropped = runBlocking { dataSource(writeRunner = writeRunner).dropStash(selector = "stash@{1}") }

            // THEN
            assertSoftly {
                applied shouldBe GitViewResult.Success(value = Unit)
                dropped shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.STASH to listOf("apply", "stash@{1}"),
                    GitCommand.STASH to listOf("drop", "stash@{1}")
                )
            }
        }

        @Test
        fun `applyStash - should report the error line and not the hint on failure`() {
            // GIVEN
            val output = "$ git stash apply\nerror: Your local changes to the following files would be overwritten by merge:\nhint: commit your changes first"
            val writeRunner = RecordingWriteRunner(results = listOf(GitCommandResult(success = false, combinedOutput = output)))

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).applyStash(selector = "stash@{0}") }

            // THEN
            result shouldBe GitViewResult.Failure(message = "error: Your local changes to the following files would be overwritten by merge:")
        }

        @Test
        fun `applyStash and dropStash - should fail without running git for an invalid selector`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val applied = runBlocking { dataSource(writeRunner = writeRunner).applyStash(selector = "--index") }
            val dropped = runBlocking { dataSource(writeRunner = writeRunner).dropStash(selector = "refs/stash") }

            // THEN
            assertSoftly {
                applied shouldBe GitViewResult.Failure(message = "Invalid stash")
                dropped shouldBe GitViewResult.Failure(message = "Invalid stash")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `resolveStash - should return the trimmed hash`() {
            // GIVEN
            val processRunner = GitViewProcessRunner {
                _,
                _
                ->
                GitProcessOutput(exitCode = 0, stdout = "abc123\n".toByteArray(), stderr = "", timedOut = false)
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).resolveStash(selector = "stash@{0}") }

            // THEN
            result shouldBe GitViewResult.Success(value = "abc123")
        }

        @Test
        fun `resolveStash - should fail without running git for an invalid selector`() {
            // GIVEN
            var ran = false
            val processRunner = GitViewProcessRunner { _, _ ->
                ran = true
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val result = runBlocking { dataSource(processRunner = processRunner).resolveStash(selector = "HEAD") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid stash")
                ran shouldBe false
            }
        }
    }

    @Nested
    inner class StashCreate {
        @Test
        fun `stashPushArguments - should include the message and the pathspec file`() {
            // GIVEN
            val pathspecFile = Path.of("/tmp/p")

            // WHEN
            val blank = GitCliGitViewDataSource.stashPushArguments(message = "", pathspecFile = pathspecFile)
            val message = GitCliGitViewDataSource.stashPushArguments(message = "test", pathspecFile = pathspecFile)

            // THEN
            assertSoftly {
                blank shouldContainExactly listOf(
                    "push",
                    "--pathspec-from-file=$pathspecFile",
                    "--pathspec-file-nul"
                )
                message shouldContainExactly listOf(
                    "push",
                    "-m",
                    "test",
                    "--pathspec-from-file=$pathspecFile",
                    "--pathspec-file-nul"
                )
                (blank + message).any { argument -> argument == "--keep-index" } shouldBe false
            }
        }

        @Test
        fun `stashPathspecFileContent - should mark every path literal and end each with NUL`() {
            // WHEN
            val content = GitCliGitViewDataSource.stashPathspecFileContent(paths = listOf("a*b.txt", "with space.txt"))

            // THEN
            content shouldBe ":(literal)a*b.txt\u0000:(literal)with space.txt\u0000"
        }

        @Test
        fun `stash - should run git stash push through the write runner`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(success = true)

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).stash(message = "test", paths = listOf("a.txt"))
            }

            // THEN
            val call = writeRunner.calls.single()
            val pathspecFile = Path.of(call.second.first { argument -> argument.startsWith("--pathspec-from-file=") }.substringAfter("="))
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                call.first shouldBe GitCommand.STASH
                call.second.take(3) shouldContainExactly listOf("push", "-m", "test")
                call.second[3] shouldBe "--pathspec-from-file=$pathspecFile"
                call.second[4] shouldBe "--pathspec-file-nul"
                Files.exists(pathspecFile) shouldBe false
            }
        }

        @Test
        fun `stash - should fail without running git when no paths are given`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).stash(message = "test", paths = emptyList())
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "No files to stash")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `stash - should report the error line on failure`() {
            // GIVEN
            val output = "$ git stash push -m test\nerror: cannot stash with unmerged entries\nhint: commit or discard them"
            val writeRunner = RecordingWriteRunner(results = listOf(GitCommandResult(success = false, combinedOutput = output)))

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).stash(message = "test", paths = listOf("a.txt"))
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "error: cannot stash with unmerged entries")
        }
    }

    @Nested
    inner class BranchDeletion {
        private fun failure(output: String): GitCommandResult {
            return GitCommandResult(success = false, combinedOutput = output)
        }

        private fun success(output: String = "$ git"): GitCommandResult {
            return GitCommandResult(success = true, combinedOutput = output)
        }

        private val remoteUrlRunner = GitViewProcessRunner { _, arguments ->
            val stdout = if (arguments ==
                listOf("remote", "-v")
            ) {
                "origin\tgit@example.org:acme/repo.git (fetch)\norigin\tgit@example.org:acme/repo.git (push)\n"
            } else {
                ""
            }
            GitProcessOutput(exitCode = 0, stdout = stdout.toByteArray(), stderr = "", timedOut = false)
        }

        @Test
        fun `deleteBranchArguments - should use -d by default and -D when forced`() {
            // WHEN
            val plain = GitCliGitViewDataSource.deleteBranchArguments(name = "feature-x", force = false)
            val forced = GitCliGitViewDataSource.deleteBranchArguments(name = "feature-x", force = true)

            // THEN
            assertSoftly {
                plain shouldContainExactly listOf("-d", "feature-x")
                forced shouldContainExactly listOf("-D", "feature-x")
            }
        }

        @Test
        fun `deleteTagArguments and deleteRemoteTagArguments - should delete the tag locally and by full ref remotely`() {
            // WHEN
            val local = GitCliGitViewDataSource.deleteTagArguments(name = "v1")
            val remote = GitCliGitViewDataSource.deleteRemoteTagArguments(remote = "origin", name = "builds/master/8")

            // THEN
            assertSoftly {
                local shouldContainExactly listOf("-d", "v1")
                remote shouldContainExactly listOf("origin", "--delete", "refs/tags/builds/master/8")
            }
        }

        @Test
        fun `deleteRemoteBranchArguments - should push a delete of the full branch ref`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.deleteRemoteBranchArguments(remote = "origin", branch = "team/feature-x")

            // THEN
            arguments shouldContainExactly listOf("origin", "--delete", "refs/heads/team/feature-x")
        }

        @Test
        fun `deleteLocalBranch - should run git branch with the arguments`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).deleteLocalBranch(name = "feature-x", force = false) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.BRANCH to listOf("-d", "feature-x"))
            }
        }

        @Test
        fun `deleteLocalBranch - should fail without running git for a name starting with a dash`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).deleteLocalBranch(name = "--force", force = true) }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "Invalid branch name")
                writeRunner.calls shouldHaveSize 0
            }
        }

        @Test
        fun `deleteLocalBranch - should report the error line and not the hint`() {
            // GIVEN
            val output = "$ git branch -d feature-x\nerror: the branch 'feature-x' is not fully merged\n" +
                "hint: If you are sure you want to delete it, run 'git branch -D feature-x'"
            val writeRunner = RecordingWriteRunner(results = listOf(failure(output = output)))

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).deleteLocalBranch(name = "feature-x", force = false) }

            // THEN
            result shouldBe GitViewResult.Failure(message = "error: the branch 'feature-x' is not fully merged")
        }

        @Test
        fun `deleteRemoteBranch - should run git push --delete with the remote url`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(results = listOf(success()))

            // WHEN
            val result =
                runBlocking {
                    dataSource(processRunner = remoteUrlRunner, writeRunner = writeRunner).deleteRemoteBranch(remote = "origin", branch = "feature-x")
                }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.PUSH to listOf("origin", "--delete", "refs/heads/feature-x"))
                writeRunner.remoteUrls shouldContainExactly listOf("git@example.org:acme/repo.git")
            }
        }

        @Test
        fun `deleteRemoteBranch - should succeed and remove the tracking ref when the branch is already gone on the server`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(failure(output = "$ git push\nerror: unable to delete 'feature-x': remote ref does not exist"), success(), success())
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).deleteRemoteBranch(remote = "origin", branch = "feature-x") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.PUSH to listOf("origin", "--delete", "refs/heads/feature-x"),
                    GitCommand.LS_REMOTE to listOf("--heads", "origin", "refs/heads/feature-x"),
                    GitCommand.BRANCH to listOf("-r", "-d", "origin/feature-x")
                )
            }
        }

        @Test
        fun `deleteRemoteBranch - should fail when the branch still exists on the server`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    failure(output = "$ git push\nremote: error: protected branch"),
                    success(output = "$ git ls-remote\nabc123\trefs/heads/feature-x")
                )
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).deleteRemoteBranch(remote = "origin", branch = "feature-x") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "remote: error: protected branch")
                writeRunner.calls.map { (command, _) -> command } shouldContainExactly listOf(GitCommand.PUSH, GitCommand.LS_REMOTE)
            }
        }

        @Test
        fun `deleteRemoteBranch - should fail with the push error when ls-remote fails`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    failure(output = "$ git push\nfatal: unable to access remote"),
                    failure(output = "$ git ls-remote\nfatal: unable to access remote")
                )
            )

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).deleteRemoteBranch(remote = "origin", branch = "feature-x") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "fatal: unable to access remote")
                writeRunner.calls shouldHaveSize 2
            }
        }

        @Test
        fun `deleteRemoteBranch - should fail without running git for an invalid remote or branch`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val source = dataSource(writeRunner = writeRunner)

            // WHEN
            val dashRemote = runBlocking { source.deleteRemoteBranch(remote = "--mirror", branch = "feature-x") }
            val blankBranch = runBlocking { source.deleteRemoteBranch(remote = "origin", branch = " ") }

            // THEN
            assertSoftly {
                dashRemote shouldBe GitViewResult.Failure(message = "Invalid remote branch name")
                blankBranch shouldBe GitViewResult.Failure(message = "Invalid remote branch name")
                writeRunner.calls shouldHaveSize 0
            }
        }

        @Test
        fun `deletionFailureMessage - should fall back to the last line when there is no error line`() {
            // WHEN
            val message = GitCliGitViewDataSource.deletionFailureMessage(combinedOutput = "$ git branch\nsomething odd happened\n")

            // THEN
            message shouldBe "something odd happened"
        }

        @Test
        fun `mergeStateArguments - should check the full branch ref against the target`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.mergeStateArguments(branch = "feature-x", target = "origin/feature-x")

            // THEN
            arguments shouldContainExactly listOf("merge-base", "--is-ancestor", "refs/heads/feature-x", "origin/feature-x")
        }

        @Test
        fun `loadBranchMergeState - should map exit codes 0, 1 and 128 to merged, unmerged and unknown`() {
            // GIVEN
            fun stateFor(exitCode: Int): BranchMergeState {
                val runner = GitViewProcessRunner { _, _ -> processOutput(exitCode = exitCode, stderr = "") }
                return runBlocking { dataSource(processRunner = runner).loadBranchMergeState(branch = "feature-x", target = "HEAD") }
            }

            // WHEN
            val states = listOf(0, 1, 128).map { exitCode -> stateFor(exitCode = exitCode) }

            // THEN
            states shouldContainExactly listOf(BranchMergeState.MERGED, BranchMergeState.UNMERGED, BranchMergeState.UNKNOWN)
        }

        @Test
        fun `loadBranchMergeState - should be unknown when git times out`() {
            // GIVEN
            val runner = GitViewProcessRunner { _, _ -> GitProcessOutput(exitCode = 1, stdout = ByteArray(0), stderr = "", timedOut = true) }

            // WHEN
            val state = runBlocking { dataSource(processRunner = runner).loadBranchMergeState(branch = "feature-x", target = "HEAD") }

            // THEN
            state shouldBe BranchMergeState.UNKNOWN
        }

        @Test
        fun `loadBranchMergeState - should be unknown without running git for an invalid name`() {
            // GIVEN
            var calls = 0
            val runner = GitViewProcessRunner { _, _ ->
                calls++
                processOutput(exitCode = 0, stderr = "")
            }

            // WHEN
            val state = runBlocking { dataSource(processRunner = runner).loadBranchMergeState(branch = "-x", target = "HEAD") }

            // THEN
            assertSoftly {
                state shouldBe BranchMergeState.UNKNOWN
                calls shouldBe 0
            }
        }
    }

    @Nested
    inner class BranchCheckout {
        @Test
        fun `branch switch arguments - should contain only the existing branch name`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.branchSwitchArguments(name = "feature-x")

            // THEN
            arguments shouldContainExactly listOf("feature-x")
        }

        @Test
        fun `checkoutBranch - should run git checkout in the data source root`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).checkoutBranch(name = "feature-x") }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.CHECKOUT to listOf("feature-x"))
                writeRunner.workingDirectories shouldContainExactly listOf(root)
            }
        }

        @Test
        fun `checkoutBranch - should report a git failure`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(success = false)

            // WHEN
            val result = runBlocking { dataSource(writeRunner = writeRunner).checkoutBranch(name = "feature-x") }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: boom")
        }

        @Test
        fun `checkoutBranch - should reject an invalid or option-like name without running git`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val invalid = runBlocking { dataSource(writeRunner = writeRunner).checkoutBranch(name = "bad..name") }
            val option = runBlocking { dataSource(writeRunner = writeRunner).checkoutBranch(name = "-force") }

            // THEN
            assertSoftly {
                invalid shouldBe GitViewResult.Failure(message = "Invalid branch name")
                option shouldBe GitViewResult.Failure(message = "Invalid branch name")
                writeRunner.calls.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class BranchCreation {
        private fun failure(output: String): GitCommandResult {
            return GitCommandResult(success = false, combinedOutput = output)
        }

        @Test
        fun `branch create arguments - should create without checkout and check out with -b`() {
            // WHEN
            val plain = GitCliGitViewDataSource.branchCreateArguments(name = "feature-x", startPoint = "refs/heads/main")
            val checkout = GitCliGitViewDataSource.branchCheckoutArguments(name = "feature-x", startPoint = "refs/heads/main")

            // THEN
            assertSoftly {
                plain shouldContainExactly listOf("feature-x", "refs/heads/main")
                checkout shouldContainExactly listOf("-b", "feature-x", "refs/heads/main")
            }
        }

        @Test
        fun `createBranch - should run git branch when checkout is false`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).createBranch(name = "feature-x", startPoint = "refs/heads/main", checkout = false)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.BRANCH to listOf("feature-x", "refs/heads/main"))
            }
        }

        @Test
        fun `createBranch - should run git checkout -b when checkout is true`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).createBranch(name = "feature-x", startPoint = "refs/heads/main", checkout = true)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.CHECKOUT to listOf("-b", "feature-x", "refs/heads/main"))
            }
        }

        @Test
        fun `createBranch - should fail without running git for an invalid name or start point`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val badName = runBlocking {
                dataSource(writeRunner = writeRunner).createBranch(name = "bad..name", startPoint = "HEAD", checkout = true)
            }
            val badStart = runBlocking {
                dataSource(writeRunner = writeRunner).createBranch(name = "feature-x", startPoint = "-HEAD", checkout = false)
            }

            // THEN
            assertSoftly {
                badName shouldBe GitViewResult.Failure(message = "Invalid branch name")
                badStart shouldBe GitViewResult.Failure(message = "Invalid start point")
                writeRunner.calls shouldHaveSize 0
            }
        }

        @Test
        fun `createBranch - should report git's first error line`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                success = false,
                results = listOf(failure(output = "git branch feature-x\nfatal: a branch named 'feature-x' already exists\nhint: use -f"))
            )

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).createBranch(name = "feature-x", startPoint = "HEAD", checkout = false)
            }

            // THEN
            result shouldBe GitViewResult.Failure(message = "fatal: a branch named 'feature-x' already exists")
        }
    }

    @Nested
    inner class BranchRename {
        private val oldBranch = "feature/old"
        private val newBranch = "feature/new"
        private val localBranch = "feature-local"
        private val commitHash = "0123456789abcdef0123456789abcdef01234567"
        private val trackingRef = "refs/remotes/origin/$oldBranch"

        private fun failure(output: String): GitCommandResult {
            return GitCommandResult(success = false, combinedOutput = output)
        }

        private fun success(output: String = "$ git"): GitCommandResult {
            return GitCommandResult(success = true, combinedOutput = output)
        }

        private fun processRunner(
            revParseOutput: GitProcessOutput = processOutput(
                exitCode = 0,
                stderr = "",
                stdout = "$commitHash\n"
            ),
            onRead: ((List<String>) -> Unit)? = null
        ): GitViewProcessRunner {
            return GitViewProcessRunner { _, arguments ->
                onRead?.invoke(arguments)
                when (arguments.firstOrNull()) {
                    "remote" -> processOutput(exitCode = 0, stderr = "")
                    "rev-parse" -> revParseOutput
                    else -> processOutput(exitCode = 0, stderr = "")
                }
            }
        }

        @Test
        fun `renameBranchArguments - should rename with -m and never force`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.renameBranchArguments(oldName = oldBranch, newName = newBranch)

            // THEN
            arguments shouldContainExactly listOf("-m", oldBranch, newBranch)
        }

        @Test
        fun `remote rename argument builders - should return the verified argument lists`() {
            // WHEN
            val fetch = GitCliGitViewDataSource.fetchRemoteBranchArguments(remote = "origin", branch = oldBranch)
            val trackingRef = GitCliGitViewDataSource.remoteTrackingRef(remote = "origin", branch = oldBranch)
            val copy = GitCliGitViewDataSource.copyRemoteBranchArguments(
                remote = "origin",
                commitHash = commitHash,
                newBranch = newBranch
            )
            val delete = GitCliGitViewDataSource.deleteRemoteBranchWithLeaseArguments(
                remote = "origin",
                branch = oldBranch,
                commitHash = commitHash
            )
            val upstream = GitCliGitViewDataSource.setUpstreamToArguments(
                remote = "origin",
                remoteBranch = newBranch,
                localBranch = localBranch
            )

            // THEN
            assertSoftly {
                fetch shouldContainExactly listOf("--no-tags", "origin", "refs/heads/$oldBranch")
                trackingRef shouldBe "refs/remotes/origin/$oldBranch"
                copy shouldContainExactly listOf(
                    "--porcelain",
                    "--force-with-lease=refs/heads/$newBranch:",
                    "origin",
                    "$commitHash:refs/heads/$newBranch"
                )
                delete shouldContainExactly listOf(
                    "--porcelain",
                    "--force-with-lease=refs/heads/$oldBranch:$commitHash",
                    "origin",
                    "--delete",
                    "refs/heads/$oldBranch"
                )
                upstream shouldContainExactly listOf("--set-upstream-to=origin/$newBranch", localBranch)
            }
        }

        @Test
        fun `renameBranch - should run git branch -m`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).renameBranch(oldName = oldBranch, newName = newBranch)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.BRANCH to listOf("-m", oldBranch, newBranch))
            }
        }

        @Test
        fun `renameBranch - should fail without running git for invalid names`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val source = dataSource(writeRunner = writeRunner)

            // WHEN
            val invalidOldName = runBlocking { source.renameBranch(oldName = "--force", newName = newBranch) }
            val invalidNewName = runBlocking { source.renameBranch(oldName = oldBranch, newName = "bad..name") }

            // THEN
            assertSoftly {
                invalidOldName shouldBe GitViewResult.Failure(message = "Invalid branch name")
                invalidNewName shouldBe GitViewResult.Failure(message = "Invalid branch name")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `renameBranch - should report git's first error line`() {
            // GIVEN
            val output = "$ git branch -m $oldBranch $newBranch\n" +
                "error: branch '$oldBranch' not found\n" +
                "hint: use another name"
            val writeRunner = RecordingWriteRunner(results = listOf(failure(output = output)))

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).renameBranch(oldName = oldBranch, newName = newBranch)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "error: branch '$oldBranch' not found")
                writeRunner.calls shouldContainExactly listOf(GitCommand.BRANCH to listOf("-m", oldBranch, newBranch))
            }
        }

        @Test
        fun `setUpstreamToArguments - should point the local branch at the remote branch`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.setUpstreamToArguments(
                remote = "origin",
                remoteBranch = newBranch,
                localBranch = localBranch
            )

            // THEN
            arguments shouldContainExactly listOf("--set-upstream-to=origin/$newBranch", localBranch)
        }

        @Test
        fun `setUpstream - should run git branch --set-upstream-to`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).setUpstream(
                    localBranch = localBranch,
                    remote = "origin",
                    remoteBranch = newBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.BRANCH to listOf("--set-upstream-to=origin/$newBranch", localBranch)
                )
            }
        }

        @Test
        fun `setUpstream - should fail without running git for invalid refs`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val source = dataSource(writeRunner = writeRunner)

            // WHEN
            val invalidLocal = runBlocking {
                source.setUpstream(localBranch = "--force", remote = "origin", remoteBranch = newBranch)
            }
            val invalidRemote = runBlocking {
                source.setUpstream(localBranch = localBranch, remote = "--upload-pack=x", remoteBranch = newBranch)
            }
            val invalidRemoteBranch = runBlocking {
                source.setUpstream(localBranch = localBranch, remote = "origin", remoteBranch = "")
            }

            // THEN
            assertSoftly {
                invalidLocal shouldBe GitViewResult.Failure(message = "Invalid branch name")
                invalidRemote shouldBe GitViewResult.Failure(message = "Invalid branch name")
                invalidRemoteBranch shouldBe GitViewResult.Failure(message = "Invalid branch name")
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `renameRemoteBranch - should fail without running git for invalid names`() {
            // GIVEN
            var processCalls = 0
            val processRunner = GitViewProcessRunner { _, _ ->
                processCalls++
                processOutput(exitCode = 0, stderr = "")
            }
            val writeRunner = RecordingWriteRunner()
            val source = dataSource(processRunner = processRunner, writeRunner = writeRunner)

            // WHEN
            val invalidRemote = runBlocking {
                source.renameRemoteBranch(remote = "--mirror", oldBranch = oldBranch, newBranch = newBranch, localBranch = localBranch)
            }
            val invalidOldBranch = runBlocking {
                source.renameRemoteBranch(remote = "origin", oldBranch = " ", newBranch = newBranch, localBranch = localBranch)
            }
            val invalidNewBranch = runBlocking {
                source.renameRemoteBranch(remote = "origin", oldBranch = oldBranch, newBranch = "bad..name", localBranch = localBranch)
            }
            val invalidLocalBranch = runBlocking {
                source.renameRemoteBranch(remote = "origin", oldBranch = oldBranch, newBranch = newBranch, localBranch = "-local")
            }

            // THEN
            assertSoftly {
                invalidRemote shouldBe GitViewResult.Failure(message = "Invalid remote branch name")
                invalidOldBranch shouldBe GitViewResult.Failure(message = "Invalid remote branch name")
                invalidNewBranch shouldBe GitViewResult.Failure(message = "Invalid remote branch name")
                invalidLocalBranch shouldBe GitViewResult.Failure(message = "Invalid remote branch name")
                processCalls shouldBe 0
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `renameRemoteBranch - should return NotCopied when the fetch fails`() {
            // GIVEN
            val output = "$ git fetch\nerror: fetch refused\nhint: try again"
            val writeRunner = RecordingWriteRunner(results = listOf(failure(output = output)))

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner(), writeRunner = writeRunner).renameRemoteBranch(
                    remote = "origin",
                    oldBranch = oldBranch,
                    newBranch = newBranch,
                    localBranch = localBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = RemoteRenameOutcome.NotCopied(reason = "error: fetch refused")
                )
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.FETCH to listOf("--no-tags", "origin", "refs/heads/$oldBranch")
                )
            }
        }

        @Test
        fun `renameRemoteBranch - should return NotCopied when rev-parse fails`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(results = listOf(success()))
            val processRunner = processRunner(
                revParseOutput = processOutput(exitCode = 128, stderr = "fatal: bad revision\n")
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner, writeRunner = writeRunner).renameRemoteBranch(
                    remote = "origin",
                    oldBranch = oldBranch,
                    newBranch = newBranch,
                    localBranch = localBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = RemoteRenameOutcome.NotCopied(reason = "fatal: bad revision")
                )
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.FETCH to listOf("--no-tags", "origin", "refs/heads/$oldBranch")
                )
            }
        }

        @Test
        fun `renameRemoteBranch - should return NotCopied when the copy is rejected`() {
            // GIVEN
            val copyOutput = "!\t$commitHash:refs/heads/$newBranch\t[rejected] (stale info)"
            val writeRunner = RecordingWriteRunner(
                results = listOf(success(), success(output = copyOutput))
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner(), writeRunner = writeRunner).renameRemoteBranch(
                    remote = "origin",
                    oldBranch = oldBranch,
                    newBranch = newBranch,
                    localBranch = localBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = RemoteRenameOutcome.NotCopied(reason = "[rejected] (stale info)")
                )
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.FETCH to listOf("--no-tags", "origin", "refs/heads/$oldBranch"),
                    GitCommand.PUSH to listOf(
                        "--porcelain",
                        "--force-with-lease=refs/heads/$newBranch:",
                        "origin",
                        "$commitHash:refs/heads/$newBranch"
                    )
                )
            }
        }

        @Test
        fun `renameRemoteBranch - should return OldKept when the delete is rejected`() {
            // GIVEN
            val copyOutput = "*\t$commitHash:refs/heads/$newBranch\t[new branch]"
            val deleteOutput = "!\t:refs/heads/$oldBranch\t[rejected] (stale info)"
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    success(),
                    success(output = copyOutput),
                    success(output = deleteOutput),
                    failure(output = "$ git ls-remote\nfatal: lookup failed")
                )
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner(), writeRunner = writeRunner).renameRemoteBranch(
                    remote = "origin",
                    oldBranch = oldBranch,
                    newBranch = newBranch,
                    localBranch = localBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = RemoteRenameOutcome.OldKept(reason = "[rejected] (stale info)")
                )
                writeRunner.calls.map { (command, _) -> command } shouldContainExactly listOf(
                    GitCommand.FETCH,
                    GitCommand.PUSH,
                    GitCommand.PUSH,
                    GitCommand.LS_REMOTE
                )
            }
        }

        @Test
        fun `renameRemoteBranch - should return UpstreamNotSet when setting the upstream fails`() {
            // GIVEN
            val copyOutput = "*\t$commitHash:refs/heads/$newBranch\t[new branch]"
            val deleteOutput = "-\t:refs/heads/$oldBranch\t[deleted]"
            val upstreamOutput = "$ git branch\nerror: upstream rejected\nhint: use another upstream"
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    success(),
                    success(output = copyOutput),
                    success(output = deleteOutput),
                    failure(output = upstreamOutput)
                )
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner(), writeRunner = writeRunner).renameRemoteBranch(
                    remote = "origin",
                    oldBranch = oldBranch,
                    newBranch = newBranch,
                    localBranch = localBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(
                    value = RemoteRenameOutcome.UpstreamNotSet(reason = "error: upstream rejected")
                )
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.FETCH to listOf("--no-tags", "origin", "refs/heads/$oldBranch"),
                    GitCommand.PUSH to listOf(
                        "--porcelain",
                        "--force-with-lease=refs/heads/$newBranch:",
                        "origin",
                        "$commitHash:refs/heads/$newBranch"
                    ),
                    GitCommand.PUSH to listOf(
                        "--porcelain",
                        "--force-with-lease=refs/heads/$oldBranch:$commitHash",
                        "origin",
                        "--delete",
                        "refs/heads/$oldBranch"
                    ),
                    GitCommand.BRANCH to listOf("--set-upstream-to=origin/$newBranch", localBranch)
                )
            }
        }

        @Test
        fun `renameRemoteBranch - should run fetch, rev-parse, copy, delete and set-upstream in order`() {
            // GIVEN
            val copyOutput = "*\t$commitHash:refs/heads/$newBranch\t[new branch]"
            val deleteOutput = "-\t:refs/heads/$oldBranch\t[deleted]"
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    success(),
                    success(output = copyOutput),
                    success(output = deleteOutput),
                    success()
                )
            )
            val processReads = mutableListOf<List<String>>()
            val processRunner = processRunner(
                onRead = { arguments ->
                    processReads += arguments
                    if (arguments.firstOrNull() == "rev-parse") {
                        writeRunner.calls.map { (command, _) -> command } shouldContainExactly listOf(GitCommand.FETCH)
                    }
                }
            )

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = processRunner, writeRunner = writeRunner).renameRemoteBranch(
                    remote = "origin",
                    oldBranch = oldBranch,
                    newBranch = newBranch,
                    localBranch = localBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = RemoteRenameOutcome.Renamed)
                processReads shouldContainExactly listOf(
                    listOf("remote", "-v"),
                    listOf("remote", "-v"),
                    listOf("rev-parse", "--verify", trackingRef)
                )
                writeRunner.calls shouldContainExactly listOf(
                    GitCommand.FETCH to listOf("--no-tags", "origin", "refs/heads/$oldBranch"),
                    GitCommand.PUSH to listOf(
                        "--porcelain",
                        "--force-with-lease=refs/heads/$newBranch:",
                        "origin",
                        "$commitHash:refs/heads/$newBranch"
                    ),
                    GitCommand.PUSH to listOf(
                        "--porcelain",
                        "--force-with-lease=refs/heads/$oldBranch:$commitHash",
                        "origin",
                        "--delete",
                        "refs/heads/$oldBranch"
                    ),
                    GitCommand.BRANCH to listOf("--set-upstream-to=origin/$newBranch", localBranch)
                )
            }
        }
    }

    @Nested
    inner class TagCreation {
        private val hash = "0123456789abcdef0123456789abcdef01234567"

        @Test
        fun `tag create arguments - should create a lightweight tag without force`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.tagCreateArguments(name = "v1.0.0", commitHash = hash)

            // THEN
            arguments shouldContainExactly listOf("v1.0.0", hash)
        }

        @Test
        fun `createTag - should run git tag at the captured commit`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).createTag(name = "v1.0.0", commitHash = hash)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Success(value = Unit)
                writeRunner.calls shouldContainExactly listOf(GitCommand.TAG to listOf("v1.0.0", hash))
                writeRunner.workingDirectories shouldContainExactly listOf(root)
            }
        }

        @Test
        fun `createTag - should fail without running git for invalid names or targets`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val dataSource = dataSource(writeRunner = writeRunner)

            // WHEN
            val invalidName = runBlocking { dataSource.createTag(name = "bad..name", commitHash = hash) }
            val optionTarget = runBlocking { dataSource.createTag(name = "v1.0.0", commitHash = "-HEAD") }
            val branchTarget = runBlocking { dataSource.createTag(name = "v1.0.0", commitHash = "refs/heads/main") }

            // THEN
            assertSoftly {
                invalidName shouldBe GitViewResult.Failure(message = "Invalid tag name")
                optionTarget shouldBe GitViewResult.Failure(message = "Invalid tag target")
                branchTarget shouldBe GitViewResult.Failure(message = "Invalid tag target")
                writeRunner.calls shouldHaveSize 0
            }
        }

        @Test
        fun `createTag - should report git's first error line without force`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                success = false,
                results = listOf(
                    GitCommandResult(
                        success = false,
                        combinedOutput = "git tag v1.0.0 $hash\nfatal: tag 'v1.0.0' already exists\nhint: use -f"
                    )
                )
            )

            // WHEN
            val result = runBlocking {
                dataSource(writeRunner = writeRunner).createTag(name = "v1.0.0", commitHash = hash)
            }

            // THEN
            assertSoftly {
                result shouldBe GitViewResult.Failure(message = "fatal: tag 'v1.0.0' already exists")
                writeRunner.calls shouldContainExactly listOf(GitCommand.TAG to listOf("v1.0.0", hash))
            }
        }
    }

    @Nested
    inner class AliasPushGuard {
        private fun remoteProcess(): GitViewProcessRunner {
            return GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "") }
        }

        @Test
        fun `pushBranches - should refuse a target that is a separate local review branch`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner).pushBranches(
                    remote = "origin",
                    branches = listOf(
                        GitPushBranch(
                            local = "diffy/pr9__feature",
                            remoteBranch = "diffy/pr9__feature",
                            setUpstream = false
                        )
                    ),
                    pushAllTags = false
                )
            }

            // THEN
            val failure = result.shouldBeInstanceOf<GitViewResult.Failure>()
            assertSoftly {
                failure.message.contains("diffy/pr9__feature") shouldBe true
                writeRunner.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `pushBranches - should allow a separate local review branch to update the pull request branch`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner).pushBranches(
                    remote = "origin",
                    branches = listOf(
                        GitPushBranch(
                            local = "diffy/pr9__feature",
                            remoteBranch = "feature",
                            setUpstream = false
                        )
                    ),
                    pushAllTags = false
                )
            }

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Success<GitPushOutcome>>()
            writeRunner.calls.first().first shouldBe GitCommand.PUSH
        }

        @Test
        fun `push - should refuse a target that is a separate local review branch`() {
            // GIVEN
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                dataSource(processRunner = remoteProcess(), writeRunner = writeRunner)
                    .push(remote = "origin", branch = "diffy/pr9__feature", setUpstream = true)
            }

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
            writeRunner.calls.shouldBeEmpty()
        }
    }

    @Nested
    inner class Hunks {
        private val oldBlob = "1111111111111111111111111111111111111111"
        private val newBlob = "2222222222222222222222222222222222222222"
        private val writtenBlob = "3333333333333333333333333333333333333333"

        private val hunk = GitDiffHunk(
            oldStart = 1,
            oldCount = 3,
            newStart = 1,
            newCount = 3,
            heading = "",
            lines = listOf(
                GitDiffLine(kind = GitDiffLineKind.CONTEXT, raw = "one", text = "one"),
                GitDiffLine(kind = GitDiffLineKind.REMOVED, raw = "two", text = "two"),
                GitDiffLine(kind = GitDiffLineKind.ADDED, raw = "TWO", text = "TWO"),
                GitDiffLine(kind = GitDiffLineKind.CONTEXT, raw = "three", text = "three")
            )
        )

        private fun diffOutput(old: String, new: String, mode: String = "100644"): String {
            return "diff --git a/file.txt b/file.txt\n"
                .plus("index $old..$new $mode\n")
                .plus("--- a/file.txt\n")
                .plus("+++ b/file.txt\n")
                .plus("@@ -1,3 +1,3 @@\n")
                .plus(" one\n")
                .plus("-two\n")
                .plus("+TWO\n")
                .plus(" three\n")
        }

        private fun indexOutput(blob: String, mode: String = "100644"): String {
            return "$mode $blob 0\tfile.txt\u0000"
        }

        private fun output(text: String): GitProcessOutput {
            return GitProcessOutput(exitCode = 0, stdout = text.toByteArray(Charsets.ISO_8859_1), stderr = "", timedOut = false)
        }

        private fun hunkDataSource(processRunner: GitViewProcessRunner, writeRunner: GitCommandRunner = RecordingWriteRunner()): GitCliGitViewDataSource {
            return GitCliGitViewDataSource(
                project = null,
                root = root,
                processRunner = processRunner,
                writeRunner = writeRunner,
                ioDispatcher = Dispatchers.Unconfined
            )
        }

        @Test
        fun `file diff arguments - should be a literal single-file diff`() {
            // WHEN
            val unstaged = GitCliGitViewDataSource.fileDiffArguments(path = "a.txt", originalPath = "old.txt", staged = false)
            val staged = GitCliGitViewDataSource.fileDiffArguments(path = "a.txt", originalPath = "old.txt", staged = true)
            val stagedSamePath = GitCliGitViewDataSource.fileDiffArguments(path = "a.txt", originalPath = "a.txt", staged = true)

            // THEN
            assertSoftly {
                unstaged shouldContainExactly listOf(
                    "diff",
                    "--no-color",
                    "--no-ext-diff",
                    "--no-textconv",
                    "--full-index",
                    "--unified=3",
                    "--src-prefix=a/",
                    "--dst-prefix=b/",
                    "--no-renames",
                    "--",
                    ":(literal)a.txt"
                )
                staged shouldContainExactly listOf(
                    "diff",
                    "--no-color",
                    "--no-ext-diff",
                    "--no-textconv",
                    "--full-index",
                    "--unified=3",
                    "--src-prefix=a/",
                    "--dst-prefix=b/",
                    "--cached",
                    "-M",
                    "--",
                    ":(literal)old.txt",
                    ":(literal)a.txt"
                )
                stagedSamePath.takeLast(2) shouldContainExactly listOf("--", ":(literal)a.txt")
            }
        }

        @Test
        fun `index arguments - should be literal and NUL separated`() {
            // WHEN / THEN
            assertSoftly {
                GitCliGitViewDataSource.indexEntryArguments(path = "a b.txt") shouldContainExactly
                    listOf("ls-files", "-s", "-z", "--", ":(literal)a b.txt")
                GitCliGitViewDataSource.catFileBlobArguments(blobId = oldBlob) shouldContainExactly
                    listOf("cat-file", "blob", oldBlob)
                GitCliGitViewDataSource.hashObjectArguments(file = Path.of("/tmp/blob")) shouldContainExactly
                    listOf("hash-object", "-w", "--no-filters", "--", "/tmp/blob")
                GitCliGitViewDataSource.updateIndexCacheInfoParameters(mode = "100644", blobId = oldBlob, path = "a,b.txt") shouldContainExactly
                    listOf("--cacheinfo", "100644,$oldBlob,a,b.txt")
                GitCliGitViewDataSource.checkAttrFilterArguments(path = "a.txt") shouldContainExactly
                    listOf("check-attr", "-z", "filter", "--", "a.txt")
            }
        }

        @Test
        fun `load file diff - should parse the output`() {
            // GIVEN
            val processRunner = HunkProcessRunner(answers = mapOf("diff" to output(diffOutput(old = oldBlob, new = newBlob))))

            // WHEN
            val result = runBlocking {
                hunkDataSource(processRunner = processRunner).loadFileDiff(path = "file.txt", originalPath = null, staged = false)
            }

            // THEN
            val diff = result.shouldBeInstanceOf<GitViewResult.Success<GitFileDiff>>().value
            assertSoftly {
                diff.hunks shouldHaveSize 1
                diff.oldBlobId shouldBe oldBlob
                processRunner.calls.single().take(1) shouldContainExactly listOf("diff")
            }
        }

        @Test
        fun `load file diff - should report a too large output`() {
            // GIVEN
            val huge = GitProcessOutput(
                exitCode = 0,
                stdout = ByteArray(GitCliGitViewDataSource.MAX_DIFF_BYTES + 1),
                stderr = "",
                timedOut = false
            )
            val processRunner = HunkProcessRunner(answers = mapOf("diff" to huge))

            // WHEN
            val result = runBlocking {
                hunkDataSource(processRunner = processRunner).loadFileDiff(path = "file.txt", originalPath = null, staged = false)
            }

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Success<GitFileDiff>>().value.tooLarge shouldBe true
        }

        @Test
        fun `load untracked file diff - should read the content`() {
            // GIVEN
            val tempDir = Files.createTempDirectory("diffy-hunk-test")
            try {
                Files.writeString(tempDir.resolve("new.txt"), "one\ntwo\n")
                val dataSource = GitCliGitViewDataSource(
                    project = null,
                    root = tempDir,
                    processRunner = HunkProcessRunner(answers = emptyMap()),
                    writeRunner = RecordingWriteRunner(),
                    ioDispatcher = Dispatchers.Unconfined
                )

                // WHEN
                val result = runBlocking { dataSource.loadUntrackedFileDiff(path = "new.txt") }

                // THEN
                val diff = result.shouldBeInstanceOf<GitViewResult.Success<GitFileDiff>>().value
                assertSoftly {
                    diff.isNewFile shouldBe true
                    diff.hunks.single().lines.map { line -> line.text } shouldContainExactly listOf("one", "two")
                }
            } finally {
                tempDir.toFile().deleteRecursively()
            }
        }

        @Test
        fun `load untracked file diff - should mark binary content`() {
            // GIVEN
            val tempDir = Files.createTempDirectory("diffy-hunk-test")
            try {
                Files.write(tempDir.resolve("image.bin"), byteArrayOf(1, 0, 2))
                val dataSource = GitCliGitViewDataSource(
                    project = null,
                    root = tempDir,
                    processRunner = HunkProcessRunner(answers = emptyMap()),
                    writeRunner = RecordingWriteRunner(),
                    ioDispatcher = Dispatchers.Unconfined
                )

                // WHEN
                val result = runBlocking { dataSource.loadUntrackedFileDiff(path = "image.bin") }

                // THEN
                result.shouldBeInstanceOf<GitViewResult.Success<GitFileDiff>>().value.isBinary shouldBe true
            } finally {
                tempDir.toFile().deleteRecursively()
            }
        }

        @Test
        fun `load untracked file diff - should refuse a path outside the root`() {
            // WHEN
            val result = runBlocking {
                hunkDataSource(processRunner = HunkProcessRunner(answers = emptyMap()))
                    .loadUntrackedFileDiff(path = "../outside.txt")
            }

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
        }

        @Test
        fun `filter attribute - should be true only for a filter value`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf("check-attr" to output("a.txt\u0000filter\u0000unspecified\u0000"))
            )
            val lfsRunner = HunkProcessRunner(
                answers = mapOf("check-attr" to output("a.txt\u0000filter\u0000lfs\u0000"))
            )

            // WHEN
            val plain = runBlocking { hunkDataSource(processRunner = processRunner).hasFilterAttribute(path = "a.txt") }
            val lfs = runBlocking { hunkDataSource(processRunner = lfsRunner).hasFilterAttribute(path = "a.txt") }

            // THEN
            plain shouldBe GitViewResult.Success(value = false)
            lfs shouldBe GitViewResult.Success(value = true)
        }

        @Test
        fun `stage hunk - should patch the index blob and update the index`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob)),
                    "ls-files" to output(indexOutput(blob = oldBlob)),
                    "cat-file" to output("one\ntwo\nthree\n"),
                    "hash-object" to output("$writtenBlob\n")
                )
            )
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner, writeRunner = writeRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result shouldBe GitViewResult.Success(value = HunkWriteOutcome.Applied)
            val call = writeRunner.calls.single()
            assertSoftly {
                call.first shouldBe GitCommand.UPDATE_INDEX
                call.second shouldContainExactly listOf("--cacheinfo", "100644,$writtenBlob,file.txt")
            }
            val tempBlob = Path.of(processRunner.calls.single { call -> call.first() == "hash-object" }.last())
            Files.exists(tempBlob) shouldBe false
        }

        @Test
        fun `unstage hunk - should revert the index blob`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob)),
                    "ls-files" to output(indexOutput(blob = newBlob)),
                    "cat-file" to output("one\nTWO\nthree\n"),
                    "hash-object" to output("$writtenBlob\n")
                )
            )
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking {
                hunkDataSource(processRunner = processRunner, writeRunner = writeRunner)
                    .unstageHunk(path = "file.txt", originalPath = null, hunk = hunk)
            }

            // THEN
            result shouldBe GitViewResult.Success(value = HunkWriteOutcome.Applied)
            val diffArguments = processRunner.calls.single { call -> call.first() == "diff" }
            diffArguments.shouldContain("--cached")
            diffArguments.shouldContain("-M")
        }

        @Test
        fun `stage hunk - should be changed when the index blob differs`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob)),
                    "ls-files" to output(indexOutput(blob = writtenBlob))
                )
            )
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner, writeRunner = writeRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result shouldBe GitViewResult.Success(value = HunkWriteOutcome.Changed)
            writeRunner.calls.shouldBeEmpty()
        }

        @Test
        fun `stage hunk - should be changed for a symlink index entry`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob, mode = "120000")),
                    "ls-files" to output(indexOutput(blob = oldBlob, mode = "120000"))
                )
            )
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner, writeRunner = writeRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result shouldBe GitViewResult.Success(value = HunkWriteOutcome.Changed)
            writeRunner.calls.shouldBeEmpty()
        }

        @Test
        fun `stage hunk - should be changed when the blob does not match`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob)),
                    "ls-files" to output(indexOutput(blob = oldBlob)),
                    "cat-file" to output("something else\n")
                )
            )
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner, writeRunner = writeRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result shouldBe GitViewResult.Success(value = HunkWriteOutcome.Changed)
            writeRunner.calls.shouldBeEmpty()
        }

        @Test
        fun `stage hunk - should fail when hash-object prints an invalid id`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob)),
                    "ls-files" to output(indexOutput(blob = oldBlob)),
                    "cat-file" to output("one\ntwo\nthree\n"),
                    "hash-object" to output("not a hash\n")
                )
            )

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
        }

        @Test
        fun `stage hunk - should fail when update-index fails`() {
            // GIVEN
            val processRunner = HunkProcessRunner(
                answers = mapOf(
                    "diff" to output(diffOutput(old = oldBlob, new = newBlob)),
                    "ls-files" to output(indexOutput(blob = oldBlob)),
                    "cat-file" to output("one\ntwo\nthree\n"),
                    "hash-object" to output("$writtenBlob\n")
                )
            )
            val writeRunner = RecordingWriteRunner(success = false)

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner, writeRunner = writeRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
        }

        @Test
        fun `stage hunk - should be changed when the hunk is gone from the diff`() {
            // GIVEN
            val processRunner = HunkProcessRunner(answers = mapOf("diff" to output("")))
            val writeRunner = RecordingWriteRunner()

            // WHEN
            val result = runBlocking { hunkDataSource(processRunner = processRunner, writeRunner = writeRunner).stageHunk(path = "file.txt", hunk = hunk) }

            // THEN
            result shouldBe GitViewResult.Success(value = HunkWriteOutcome.Changed)
            writeRunner.calls.shouldBeEmpty()
        }
    }
}

private class HunkProcessRunner(private val answers: Map<String, GitProcessOutput>) : GitViewProcessRunner {
    val calls = mutableListOf<List<String>>()

    override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
        calls += arguments
        return answers[arguments.first()] ?: GitProcessOutput(exitCode = 1, stdout = ByteArray(0), stderr = "unexpected", timedOut = false)
    }
}