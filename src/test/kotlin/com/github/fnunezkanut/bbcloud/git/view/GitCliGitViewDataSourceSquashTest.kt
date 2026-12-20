package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitCliGitViewDataSourceSquashTest {
    private val root = Path.of("/repo")
    private val mainTip = "d".repeat(40)
    private val base = "b".repeat(40)

    private class RecordingWriteRunner(private val success: Boolean = true, results: List<GitCommandResult> = emptyList()) : GitCommandRunner {
        val calls = mutableListOf<Pair<GitCommand, List<String>>>()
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
            return scripted.removeFirstOrNull() ?: GitCommandResult(success = success, combinedOutput = "$ git\nfatal: boom")
        }
    }

    private class SquashProcessRunner(private val tip: String, private val log: String, private val commitTreeHashes: List<String> = emptyList()) :
        GitViewProcessRunner {
        val commitTreeEnvironments = mutableListOf<Map<String, String>>()
        private val remainingHashes = ArrayDeque(commitTreeHashes)

        override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
            return when (arguments.firstOrNull()) {
                "rev-parse" -> output(stdout = "$tip\n")
                "symbolic-ref" -> output(stdout = "refs/heads/main\n")
                "log" -> output(stdout = log)
                "remote" -> output(stdout = "")
                else -> output()
            }
        }

        override fun run(workingDir: Path, arguments: List<String>, environment: Map<String, String>): GitProcessOutput {
            if (arguments.firstOrNull() == "commit-tree") {
                commitTreeEnvironments += environment
                val hash = remainingHashes.removeFirstOrNull()
                    ?: return GitProcessOutput(exitCode = 1, stdout = ByteArray(0), stderr = "boom", timedOut = false)
                return output(stdout = "$hash\n")
            }
            return run(workingDir = workingDir, arguments = arguments)
        }

        private fun output(stdout: String = ""): GitProcessOutput {
            return GitProcessOutput(exitCode = 0, stdout = stdout.toByteArray(), stderr = "", timedOut = false)
        }
    }

    @Test
    fun `squash arguments - should build git commands`() {
        // GIVEN
        val messageFile = Path.of("/tmp/message.txt")

        // THEN
        assertSoftly {
            GitCliGitViewDataSource.commitMessagesArguments(hashes = listOf("a", "b")) shouldBe
                listOf("show", "-s", "--no-color", "--encoding=UTF-8", "--format=%H%x1f%B%x1e", "a", "b", "--")
            GitCliGitViewDataSource.refsContainingArguments(commitHash = "abc") shouldBe listOf(
                "for-each-ref",
                "--contains",
                "abc",
                "--format=%(refname)%1f%(objecttype)%1f%(objectname)%1f%(*objectname)",
                "refs/heads",
                "refs/remotes",
                "refs/tags"
            )
            GitCliGitViewDataSource.rewriteCommitsArguments(baseHash = "base", tipHash = "tip") shouldBe listOf(
                "log",
                "--first-parent",
                "--no-color",
                "--encoding=UTF-8",
                "--date=raw",
                "--format=%H%x1f%P%x1f%T%x1f%an%x1f%ae%x1f%ad%x1f%B%x1e",
                "base..tip",
                "--"
            )
            GitCliGitViewDataSource.commitTreeArguments(
                treeHash = "tree",
                parentHash = "parent",
                messageFile = messageFile
            ) shouldBe listOf("commit-tree", "tree", "-p", "parent", "-F", messageFile.toString())
            GitCliGitViewDataSource.commitAuthorEnvironment(
                name = "A",
                email = "a@example.com",
                rawDate = "1700000000 +0000"
            ) shouldBe mapOf(
                "GIT_AUTHOR_NAME" to "A",
                "GIT_AUTHOR_EMAIL" to "a@example.com",
                "GIT_AUTHOR_DATE" to "1700000000 +0000"
            )
            GitCliGitViewDataSource.updateRefParameters(
                fullName = "refs/heads/main",
                newHash = "new",
                oldHash = "old",
                reason = "diffy: squash"
            ) shouldBe listOf("-m", "diffy: squash", "refs/heads/main", "new", "old")
            GitCliGitViewDataSource.forcePushWithLeaseParameters(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "main",
                expectedRemoteHash = "old"
            ) shouldBe listOf(
                "--porcelain",
                "--force-with-lease=refs/heads/main:old",
                "origin",
                "refs/heads/main:refs/heads/main"
            )
            GitCliGitViewDataSource.isValidUpdateRefName(fullName = "refs/heads/feature/x") shouldBe true
            GitCliGitViewDataSource.isValidUpdateRefName(fullName = "refs/tags/v1") shouldBe true
            GitCliGitViewDataSource.isValidUpdateRefName(fullName = "refs/remotes/origin/main") shouldBe false
            GitCliGitViewDataSource.isValidUpdateRefName(fullName = "refs/heads/bad..name") shouldBe false
        }
    }

    @Test
    fun `loadCommitMessages - should read the full messages keyed by hash`() =
        runBlocking<Unit> {
            // GIVEN
            val hash = "a".repeat(40)
            val runner = object : GitViewProcessRunner {
                override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
                    return GitProcessOutput(
                        exitCode = 0,
                        stdout = "$hash${FIELD}Subject\n\nBody\n$RECORD\n".toByteArray(),
                        stderr = "",
                        timedOut = false
                    )
                }
            }
            val dataSource = dataSource(processRunner = runner)

            // WHEN
            val result = dataSource.loadCommitMessages(hashes = listOf(hash))

            // THEN
            (result as GitViewResult.Success).value shouldBe mapOf(hash to "Subject\n\nBody")
        }

    @Test
    fun `loadCommitMessages - should refuse invalid hashes without running git`() =
        runBlocking<Unit> {
            // GIVEN
            var ran = false
            val runner = GitViewProcessRunner { _, _ ->
                ran = true
                GitProcessOutput(exitCode = 0, stdout = ByteArray(0), stderr = "", timedOut = false)
            }
            val dataSource = dataSource(processRunner = runner)

            // WHEN
            val result = dataSource.loadCommitMessages(hashes = listOf("short"))

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
            ran shouldBe false
        }

    @Test
    fun `loadRefsContaining - should parse refs with their targets`() =
        runBlocking<Unit> {
            // GIVEN
            val hash = "a".repeat(40)
            val output = listOf(
                "refs/heads/main${FIELD}commit${FIELD}$hash$FIELD",
                "refs/tags/v1${FIELD}tag${FIELD}${"c".repeat(40)}${FIELD}$hash"
            ).joinToString(separator = "\n")
            val dataSource = dataSource(processRunner = runnerWith(stdout = output))

            // WHEN
            val result = dataSource.loadRefsContaining(commitHash = hash)

            // THEN
            (result as GitViewResult.Success).value shouldContainExactly listOf(
                GitContainingRef(fullName = "refs/heads/main", targetHash = hash, annotatedTag = false),
                GitContainingRef(fullName = "refs/tags/v1", targetHash = hash, annotatedTag = true)
            )
        }

    @Test
    fun `squashCommits - should squash the tip commits and keep the oldest author`() =
        runBlocking<Unit> {
            // GIVEN
            val oldest = entry("c", parent = base, name = "Oldest", email = "old@example.com", date = "1700000000 +0000")
            val newest = entry("d", parent = "c", name = "Newest", email = "new@example.com", date = "1700000100 +0000")
            val runner = SquashProcessRunner(
                tip = mainTip,
                log = listOf(newest, oldest).joinToString(separator = "\n") { record(it) },
                commitTreeHashes = listOf("1".repeat(40))
            )
            val writeRunner = RecordingWriteRunner(results = listOf(GitCommandResult(success = true, combinedOutput = "")))
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = mainTip,
                newestHash = mainTip,
                oldestHash = hashOf("c"),
                baseHash = base,
                message = "Combined message"
            )

            // THEN
            val squash = (result as GitViewResult.Success).value
            squash.squashCommitHash shouldBe "1".repeat(40)
            squash.newTipHash shouldBe "1".repeat(40)
            squash.previousTipHash shouldBe mainTip
            squash.rewritten shouldBe mapOf(hashOf("c") to "1".repeat(40), mainTip to "1".repeat(40))
            runner.commitTreeEnvironments.single()["GIT_AUTHOR_NAME"] shouldBe "Oldest"
            runner.commitTreeEnvironments.single()["GIT_AUTHOR_EMAIL"] shouldBe "old@example.com"
            runner.commitTreeEnvironments.single()["GIT_AUTHOR_DATE"] shouldBe "1700000000 +0000"
            writeRunner.calls.single().first shouldBe GitCommand.UPDATE_REF
            writeRunner.calls.single().second shouldBe listOf(
                "-m",
                "diffy: squash 2 commits",
                "refs/heads/main",
                "1".repeat(40),
                mainTip
            )
        }

    @Test
    fun `squashCommits - should recreate descendants oldest first with their own authors`() =
        runBlocking<Unit> {
            // GIVEN
            val oldest = entry("c", parent = base, name = "Oldest", email = "old@example.com", date = "1700000000 +0000")
            val middle = entry("d", parent = "c", name = "Middle", email = "middle@example.com", date = "1700000100 +0000")
            val tip = entry("e", parent = "d", name = "Tip", email = "tip@example.com", date = "1700000200 +0000")
            val runner = SquashProcessRunner(
                tip = hashOf("e"),
                log = listOf(tip, middle, oldest).joinToString(separator = "\n") { record(it) },
                commitTreeHashes = listOf("1".repeat(40), "2".repeat(40))
            )
            val writeRunner = RecordingWriteRunner(results = listOf(GitCommandResult(success = true, combinedOutput = "")))
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = hashOf("e"),
                newestHash = hashOf("d"),
                oldestHash = hashOf("c"),
                baseHash = base,
                message = "Combined"
            )

            // THEN
            val squash = (result as GitViewResult.Success).value
            squash.newTipHash shouldBe "2".repeat(40)
            squash.rewritten shouldBe mapOf(
                hashOf("c") to "1".repeat(40),
                hashOf("d") to "1".repeat(40),
                hashOf("e") to "2".repeat(40)
            )
            runner.commitTreeEnvironments.map { env -> env["GIT_AUTHOR_NAME"] } shouldContainExactly listOf("Oldest", "Tip")
            writeRunner.calls.single().second.takeLast(2) shouldBe listOf("2".repeat(40), hashOf("e"))
        }

    @Test
    fun `squashCommits - should write nothing when the branch moved`() =
        runBlocking<Unit> {
            // GIVEN
            val runner = SquashProcessRunner(tip = "e".repeat(40), log = "")
            val writeRunner = RecordingWriteRunner()
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = mainTip,
                newestHash = mainTip,
                oldestHash = hashOf("c"),
                baseHash = base,
                message = "Combined"
            )

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
            writeRunner.calls.shouldBeEmpty()
            runner.commitTreeEnvironments.shouldBeEmpty()
        }

    @Test
    fun `squashCommits - should write nothing for a merge in the rewritten range`() =
        runBlocking<Unit> {
            // GIVEN
            val merge = entry("c", parents = listOf(base, "9"), name = "Merge", email = "m@example.com", date = "1 +0000")
            val tip = entry("d", parent = "c", name = "Tip", email = "t@example.com", date = "2 +0000")
            val runner = SquashProcessRunner(
                tip = mainTip,
                log = listOf(tip, merge).joinToString(separator = "\n") { record(it) }
            )
            val writeRunner = RecordingWriteRunner()
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = mainTip,
                newestHash = mainTip,
                oldestHash = hashOf("c"),
                baseHash = base,
                message = "Combined"
            )

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
            writeRunner.calls.shouldBeEmpty()
            runner.commitTreeEnvironments.shouldBeEmpty()
        }

    @Test
    fun `squashCommits - should not update the branch when commit-tree fails`() =
        runBlocking<Unit> {
            // GIVEN
            val oldest = entry("c", parent = base, name = "Oldest", email = "old@example.com", date = "1 +0000")
            val tip = entry("d", parent = "c", name = "Tip", email = "t@example.com", date = "2 +0000")
            val runner = SquashProcessRunner(
                tip = mainTip,
                log = listOf(tip, oldest).joinToString(separator = "\n") { record(it) }
            )
            val writeRunner = RecordingWriteRunner()
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = mainTip,
                newestHash = mainTip,
                oldestHash = hashOf("c"),
                baseHash = base,
                message = "Combined"
            )

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
            writeRunner.calls.shouldBeEmpty()
        }

    @Test
    fun `squashCommits - should fail when update-ref is rejected`() =
        runBlocking<Unit> {
            // GIVEN
            val oldest = entry("c", parent = base, name = "Oldest", email = "old@example.com", date = "1 +0000")
            val tip = entry("d", parent = "c", name = "Tip", email = "t@example.com", date = "2 +0000")
            val runner = SquashProcessRunner(
                tip = mainTip,
                log = listOf(tip, oldest).joinToString(separator = "\n") { record(it) },
                commitTreeHashes = listOf("1".repeat(40))
            )
            val writeRunner = RecordingWriteRunner(
                results = listOf(GitCommandResult(success = false, combinedOutput = "fatal: cannot lock ref"))
            )
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.squashCommits(
                branch = "main",
                expectedTipHash = mainTip,
                newestHash = mainTip,
                oldestHash = hashOf("c"),
                baseHash = base,
                message = "Combined"
            )

            // THEN
            (result as GitViewResult.Failure).message shouldBe "fatal: cannot lock ref"
        }

    @Test
    fun `updateRefs - should stop after a failed compare-and-swap`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(success = true, combinedOutput = ""),
                    GitCommandResult(success = false, combinedOutput = "fatal: cannot lock ref")
                )
            )
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)
            val updates = listOf(
                GitRefUpdate(fullName = "refs/heads/main", newHash = "1".repeat(40), expectedOldHash = "2".repeat(40)),
                GitRefUpdate(fullName = "refs/tags/v1", newHash = "3".repeat(40), expectedOldHash = "4".repeat(40)),
                GitRefUpdate(fullName = "refs/tags/v2", newHash = "5".repeat(40), expectedOldHash = "6".repeat(40))
            )

            // WHEN
            val result = dataSource.updateRefs(updates = updates, reason = "diffy: undo squash")

            // THEN
            val outcomes = (result as GitViewResult.Success).value
            outcomes.map { outcome -> outcome.updated } shouldContainExactly listOf(true, false)
            writeRunner.calls.size shouldBe 2
            writeRunner.calls[0].second shouldBe listOf(
                "-m",
                "diffy: undo squash",
                "refs/heads/main",
                "1".repeat(40),
                "2".repeat(40)
            )
        }

    @Test
    fun `updateRefs - should refuse names outside branches and tags without running git`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // WHEN
            val result = dataSource.updateRefs(
                updates = listOf(
                    GitRefUpdate(fullName = "refs/remotes/origin/main", newHash = "1".repeat(40), expectedOldHash = "2".repeat(40))
                ),
                reason = "test"
            )

            // THEN
            result.shouldBeInstanceOf<GitViewResult.Failure>()
            writeRunner.calls.shouldBeEmpty()
        }

    @Test
    fun `forcePushWithLease - should pass the explicit lease and return the accepted status`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(
                        success = true,
                        combinedOutput = "+\trefs/heads/main:refs/heads/main\tforced update"
                    )
                )
            )
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // WHEN
            val result = dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "feature/x",
                expectedRemoteHash = "a".repeat(40),
                isProtected = false
            )

            // THEN
            (result as GitViewResult.Success).value.accepted shouldBe true
            writeRunner.calls.single().first shouldBe GitCommand.PUSH
            writeRunner.calls.single().second shouldBe listOf(
                "--porcelain",
                "--force-with-lease=refs/heads/feature/x:${"a".repeat(40)}",
                "origin",
                "refs/heads/main:refs/heads/feature/x"
            )
        }

    @Test
    fun `forcePushWithLease - should return a rejected status`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(
                        success = false,
                        combinedOutput = "!\trefs/heads/main:refs/heads/feature/x\t[rejected] (stale info)"
                    )
                )
            )
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // WHEN
            val result = dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "feature/x",
                expectedRemoteHash = "a".repeat(40),
                isProtected = false
            )

            // THEN
            val status = (result as GitViewResult.Success).value
            status.accepted shouldBe false
            status.summary shouldBe "[rejected] (stale info)"
        }

    @Test
    fun `forcePushWithLease - should refuse aliases trunks and protected branches without running git`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner()
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // THEN
            dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "diffy/pr1",
                expectedRemoteHash = "a".repeat(40),
                isProtected = false
            ).shouldBeInstanceOf<GitViewResult.Failure>()
            dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "main",
                expectedRemoteHash = "a".repeat(40),
                isProtected = false
            ).shouldBeInstanceOf<GitViewResult.Failure>()
            dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "feature/x",
                expectedRemoteHash = "a".repeat(40),
                isProtected = true
            ).shouldBeInstanceOf<GitViewResult.Failure>()
            writeRunner.calls.shouldBeEmpty()
        }

    @Test
    fun `forcePushWithLease - should fail without a per-ref result`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(GitCommandResult(success = false, combinedOutput = "fatal: authentication failed"))
            )
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // WHEN
            val result = dataSource.forcePushWithLease(
                remote = "origin",
                localBranch = "main",
                remoteBranch = "feature/x",
                expectedRemoteHash = "a".repeat(40),
                isProtected = false
            )

            // THEN
            (result as GitViewResult.Failure).message shouldBe "fatal: authentication failed"
        }

    @Test
    fun `fetchRemoteBranchTip - should return the tracking ref commit`() =
        runBlocking<Unit> {
            // GIVEN
            val hash = "a".repeat(40)
            val runner = object : GitViewProcessRunner {
                override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
                    val stdout = if (arguments.firstOrNull() == "rev-parse") "$hash\n" else ""
                    return GitProcessOutput(exitCode = 0, stdout = stdout.toByteArray(), stderr = "", timedOut = false)
                }
            }
            val writeRunner = RecordingWriteRunner(results = listOf(GitCommandResult(success = true, combinedOutput = "")))
            val dataSource = dataSource(processRunner = runner, writeRunner = writeRunner)

            // WHEN
            val result = dataSource.fetchRemoteBranchTip(remote = "origin", branch = "feature/x")

            // THEN
            (result as GitViewResult.Success).value shouldBe hash
            writeRunner.calls.single().first shouldBe GitCommand.FETCH
            writeRunner.calls.single().second shouldBe listOf("--no-tags", "origin", "refs/heads/feature/x")
        }

    @Test
    fun `fetchRemoteBranchTip - should return null when the branch is gone`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(success = false, combinedOutput = "fatal: couldn't find remote ref"),
                    GitCommandResult(success = true, combinedOutput = "")
                )
            )
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // WHEN
            val result = dataSource.fetchRemoteBranchTip(remote = "origin", branch = "feature/x")

            // THEN
            (result as GitViewResult.Success).value shouldBe null
        }

    @Test
    fun `fetchRemoteBranchTip - should fail when the fetch fails and the branch still exists`() =
        runBlocking<Unit> {
            // GIVEN
            val writeRunner = RecordingWriteRunner(
                results = listOf(
                    GitCommandResult(success = false, combinedOutput = "fatal: network down"),
                    GitCommandResult(success = true, combinedOutput = "abc123\trefs/heads/feature/x")
                )
            )
            val dataSource = dataSource(processRunner = runnerWith(stdout = ""), writeRunner = writeRunner)

            // WHEN
            val result = dataSource.fetchRemoteBranchTip(remote = "origin", branch = "feature/x")

            // THEN
            (result as GitViewResult.Failure).message shouldBe "fatal: network down"
        }

    private fun dataSource(processRunner: GitViewProcessRunner, writeRunner: GitCommandRunner = RecordingWriteRunner()): GitCliGitViewDataSource {
        return GitCliGitViewDataSource(
            project = null,
            root = root,
            processRunner = processRunner,
            writeRunner = writeRunner,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private fun runnerWith(stdout: String): GitViewProcessRunner {
        return GitViewProcessRunner { _, _ ->
            GitProcessOutput(exitCode = 0, stdout = stdout.toByteArray(), stderr = "", timedOut = false)
        }
    }

    private data class RewriteEntry(val hash: String, val parents: List<String>, val name: String, val email: String, val date: String)

    private fun entry(hash: String, parent: String, name: String, email: String, date: String): RewriteEntry {
        return entry(hash = hash, parents = listOf(parent), name = name, email = email, date = date)
    }

    private fun entry(hash: String, parents: List<String>, name: String, email: String, date: String): RewriteEntry {
        return RewriteEntry(
            hash = hashOf(hash),
            parents = parents.map { parent -> fullHash(parent) },
            name = name,
            email = email,
            date = date
        )
    }

    private fun fullHash(value: String): String {
        if (value.length == 40) {
            return value
        }
        return value.single().toString().repeat(40)
    }

    private fun hashOf(value: String): String {
        return value.single().toString().repeat(40)
    }

    private fun record(entry: RewriteEntry): String {
        return listOf(
            entry.hash,
            entry.parents.joinToString(separator = " "),
            "tree-${entry.name}",
            entry.name,
            entry.email,
            entry.date,
            "Message of ${entry.name}\n"
        ).joinToString(separator = FIELD.toString()) + RECORD
    }

    private companion object {
        val RECORD = GitViewRecordSeparators.RECORD
        val FIELD = GitViewRecordSeparators.FIELD
    }
}