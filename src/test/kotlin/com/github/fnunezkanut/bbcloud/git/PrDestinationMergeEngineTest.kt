package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class PrDestinationMergeEngineTest {
    private data class Call(val command: GitCommand, val parameters: List<String>, val remoteUrl: String?, val background: Boolean)

    /** A scripted git that answers the commands of the sync, records every call and never runs a real process. */
    private class FakeGit : GitCommandRunner {
        val calls = mutableListOf<Call>()
        val revisions = mutableMapOf(
            "HEAD" to "headhash",
            "refs/remotes/origin/feature/foo" to "headhash",
            "refs/remotes/origin/main" to "desthash"
        )
        var fetchSucceeds = true
        var failingFetchBranches = mutableSetOf<String>()
        var currentBranch = "feature/foo"
        var statusSucceeds = true
        var statusOutput = ""
        var mergeBaseSucceeds = false
        var mergeTreeExitCode = 0
        var mergeSucceeds = true
        var mergeHeadExists = false
        var abortSucceeds = true
        var pushSucceeds = true

        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            calls += Call(command = command, parameters = parameters, remoteUrl = remoteUrl, background = background)
            return when (command) {
                GitCommand.FETCH -> fetch(parameters = parameters)
                GitCommand.REV_PARSE -> revParse(parameters = parameters)
                GitCommand.STATUS -> result(success = statusSucceeds, output = statusOutput)
                GitCommand.MERGE_BASE -> result(success = mergeBaseSucceeds)
                GitCommand.MERGE_TREE -> mergeTree()
                GitCommand.MERGE -> merge(parameters = parameters)
                GitCommand.PUSH -> result(success = pushSucceeds, output = "remote: push rejected")
                else -> result(success = true)
            }
        }

        private fun fetch(parameters: List<String>): GitCommandResult {
            if (!fetchSucceeds) {
                return result(success = false)
            }
            val failed = failingFetchBranches.any { branch ->
                parameters.any { parameter -> parameter.contains("refs/heads/$branch:") }
            }
            return result(success = !failed)
        }

        private fun revParse(parameters: List<String>): GitCommandResult {
            if (parameters.contains("--abbrev-ref")) {
                return result(success = true, output = currentBranch)
            }
            if (parameters.contains("MERGE_HEAD")) {
                return if (mergeHeadExists) {
                    result(success = true, output = "mergeheadhash")
                } else {
                    result(success = false, exitCode = 1)
                }
            }
            val ref = parameters.last().removeSuffix("^{commit}")
            val revision = revisions[ref]
            return if (revision == null) {
                result(success = false, exitCode = 128)
            } else {
                result(success = true, output = revision)
            }
        }

        private fun mergeTree(): GitCommandResult {
            return result(success = mergeTreeExitCode == 0, exitCode = mergeTreeExitCode, output = "treehash")
        }

        private fun merge(parameters: List<String>): GitCommandResult {
            if (parameters == listOf("--abort")) {
                return result(success = abortSucceeds)
            }
            if (!mergeSucceeds) {
                return result(success = false, exitCode = 1, output = "CONFLICT (content): Merge conflict in file.txt")
            }
            revisions["HEAD"] = "mergedhash"
            return result(success = true)
        }

        private fun result(success: Boolean, exitCode: Int = if (success) 0 else 1, output: String = ""): GitCommandResult {
            val body = listOf("$ git command", output).filter { part -> part.isNotEmpty() }.joinToString(separator = "\n")
            return GitCommandResult(success = success, combinedOutput = body, exitCode = exitCode)
        }
    }

    private val project = mockk<Project>(relaxed = true)
    private val root: Path = Path.of("/tmp/my-repo")

    private fun engineWith(fake: FakeGit): PrDestinationMergeEngine {
        return PrDestinationMergeEngine(
            gitRunner = fake,
            syncEngine = PrBranchSyncEngine(gitRunner = fake)
        )
    }

    private fun FakeGit.commands(): List<GitCommand> {
        return calls.map { call -> call.command }
    }

    private fun FakeGit.callOf(command: GitCommand): Call {
        return calls.first { call -> call.command == command }
    }

    @Test
    fun `mergeAndPush - should stop when the fetch fails`() {
        // GIVEN
        val fake = FakeGit()
        fake.fetchSucceeds = false
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.FetchFailed
        fake.commands() shouldNotContain GitCommand.MERGE
        fake.commands() shouldNotContain GitCommand.PUSH
    }

    @Test
    fun `mergeAndPush - should stop when either branch cannot be fetched`() {
        // GIVEN
        val destinationFailure = FakeGit()
        destinationFailure.failingFetchBranches.add("main")
        val sourceFailure = FakeGit()
        sourceFailure.failingFetchBranches.add("feature/foo")

        // WHEN
        val destinationOutcome = engineWith(fake = destinationFailure).mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )
        val sourceOutcome = engineWith(fake = sourceFailure).mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        assertSoftly {
            destinationOutcome shouldBe SyncNowOutcome.FetchFailed
            sourceOutcome shouldBe SyncNowOutcome.FetchFailed
            destinationFailure.calls.count { call -> call.command == GitCommand.FETCH } shouldBe 1
            sourceFailure.calls.count { call -> call.command == GitCommand.FETCH } shouldBe 2
            destinationFailure.commands() shouldNotContain GitCommand.MERGE
            sourceFailure.commands() shouldNotContain GitCommand.MERGE
        }
    }

    @Test
    fun `mergeAndPush - should stop on a detached head`() {
        // GIVEN
        val fake = FakeGit()
        fake.currentBranch = "HEAD"
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.NotReady(SyncNowBlockReason.DetachedHead)
        fake.commands() shouldNotContain GitCommand.MERGE
    }

    @Test
    fun `mergeAndPush - should stop with uncommitted changes`() {
        // GIVEN
        val fake = FakeGit()
        fake.statusOutput = " M file.txt"
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.NotReady(SyncNowBlockReason.UncommittedChanges)
        fake.commands() shouldNotContain GitCommand.MERGE
    }

    @Test
    fun `mergeAndPush - should stop when the local branch differs from the remote source`() {
        // GIVEN
        val fake = FakeGit()
        fake.revisions["refs/remotes/origin/feature/foo"] = "remotehash"
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.NotReady(SyncNowBlockReason.BranchNotInSyncWithRemote)
        fake.commands() shouldNotContain GitCommand.MERGE
    }

    @Test
    fun `mergeAndPush - should stop when the destination is already merged`() {
        // GIVEN
        val fake = FakeGit()
        fake.mergeBaseSucceeds = true
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.AlreadyUpToDate
        fake.commands() shouldNotContain GitCommand.MERGE
        fake.commands() shouldNotContain GitCommand.PUSH
    }

    @Test
    fun `mergeAndPush - should stop when the merge has conflicts`() {
        // GIVEN
        val fake = FakeGit()
        fake.mergeTreeExitCode = 1
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.Conflicts
        fake.commands() shouldNotContain GitCommand.MERGE
    }

    @Test
    fun `mergeAndPush - should stop when the merge check is not supported`() {
        // GIVEN
        val fake = FakeGit()
        fake.mergeTreeExitCode = 129
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.CheckFailed
        fake.commands() shouldNotContain GitCommand.MERGE
    }

    @Test
    fun `mergeAndPush - should abort a failed merge that left merge state`() {
        // GIVEN
        val fake = FakeGit()
        fake.mergeSucceeds = false
        fake.mergeHeadExists = true
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome.shouldBeInstanceOf<SyncNowOutcome.MergeFailed>()
        outcome.aborted shouldBe true
        outcome.gitMessage shouldBe "CONFLICT (content): Merge conflict in file.txt"
        fake.calls.map { call -> call.parameters } shouldContain listOf("--abort")
        fake.commands() shouldNotContain GitCommand.PUSH
    }

    @Test
    fun `mergeAndPush - should keep the merge and report a failed push`() {
        // GIVEN
        val fake = FakeGit()
        fake.pushSucceeds = false
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.PushFailed(gitMessage = "remote: push rejected")
        fake.calls.flatMap { call -> call.parameters } shouldNotContain "--force"
        fake.calls.flatMap { call -> call.parameters }.any { parameter -> parameter == "reset" } shouldBe false
    }

    @Test
    fun `mergeAndPush - should merge the exact destination and push without force`() {
        // GIVEN
        val fake = FakeGit()
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = "https://x-token-auth:secret@bitbucket.org/acme-workspace/my-repo.git",
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.Pushed(headRevision = "mergedhash")
        val merge = fake.callOf(GitCommand.MERGE)
        merge.parameters shouldContain "desthash"
        merge.parameters shouldContain "Merged main into feature/foo"
        merge.parameters shouldContain "--ff"
        merge.parameters shouldNotContain "--no-ff"
        val push = fake.callOf(GitCommand.PUSH)
        push.parameters shouldBe listOf("origin", "HEAD:refs/heads/feature/foo")
        push.remoteUrl shouldBe "https://x-token-auth:secret@bitbucket.org/acme-workspace/my-repo.git"
    }

    @Test
    fun `mergeAndPush - should strip remote and refs prefixes when the summary names a prefixed branch`() {
        // GIVEN
        val fake = FakeGit()
        val engine = engineWith(fake = fake)

        // WHEN
        val outcome = engine.mergeAndPush(
            project = project,
            root = root,
            remoteName = "origin",
            remoteUrl = null,
            sourceBranch = "origin/feature/foo",
            destinationBranch = "refs/heads/main"
        )

        // THEN
        outcome shouldBe SyncNowOutcome.Pushed(headRevision = "mergedhash")
        fake.callOf(GitCommand.MERGE).parameters shouldContain "desthash"
        fake.callOf(GitCommand.PUSH).parameters shouldBe listOf("origin", "HEAD:refs/heads/feature/foo")
    }

    @Test
    fun `checkConflicts - should run merge-tree in the background and map the exit code`() {
        // GIVEN
        val fake = FakeGit()
        fake.mergeTreeExitCode = 0
        val engine = engineWith(fake = fake)

        // WHEN
        val clean = engine.checkConflicts(
            project = project,
            root = root,
            oursRevision = "headhash",
            theirsRevision = "desthash"
        )
        fake.mergeTreeExitCode = 1
        val conflicts = engine.checkConflicts(
            project = project,
            root = root,
            oursRevision = "headhash",
            theirsRevision = "desthash"
        )

        // THEN
        clean shouldBe MergeConflictCheckResult.Clean
        conflicts shouldBe MergeConflictCheckResult.Conflicts
        val check = fake.calls.last()
        check.command shouldBe GitCommand.MERGE_TREE
        check.background shouldBe true
        check.parameters shouldBe listOf("--write-tree", "--no-messages", "--name-only", "headhash", "desthash")
    }

    @Test
    fun `checkConflicts - should report unknown for blank revisions`() {
        // GIVEN
        val fake = FakeGit()
        val engine = engineWith(fake = fake)

        // WHEN
        val result = engine.checkConflicts(
            project = project,
            root = root,
            oursRevision = " ",
            theirsRevision = "desthash"
        )

        // THEN
        result shouldBe MergeConflictCheckResult.Unknown
        fake.calls.isEmpty() shouldBe true
    }
}