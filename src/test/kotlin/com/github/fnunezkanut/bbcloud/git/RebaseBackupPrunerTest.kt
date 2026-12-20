package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Tag("unit")
class RebaseBackupPrunerTest {
    @TempDir
    lateinit var temp: Path

    private var now: Instant = Instant.fromEpochSeconds(0)

    private class RecordingRunner : GitCommandRunner {
        val calls = mutableListOf<Pair<GitCommand, List<String>>>()
        var forEachRefOutput = ""
        var commonDir = ""
        var failingDeletes = emptySet<String>()

        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            calls += command to parameters
            return when {
                command == GitCommand.FOR_EACH_REF -> {
                    success(forEachRefOutput)
                }
                command == GitCommand.REV_PARSE -> {
                    success(commonDir)
                }
                command == GitCommand.UPDATE_REF && parameters.firstOrNull() == "-d" -> {
                    if (parameters[1] in failingDeletes) GitCommandResult(success = false, combinedOutput = "locked") else success("")
                }
                else -> {
                    GitCommandResult(success = false, combinedOutput = "unexpected $command $parameters")
                }
            }
        }

        private fun success(output: String): GitCommandResult {
            return GitCommandResult(success = true, combinedOutput = output)
        }

        fun deletedRefs(): List<Pair<String, String>> {
            return calls.filter { (command, parameters) -> command == GitCommand.UPDATE_REF && parameters.firstOrNull() == "-d" }
                .map { (_, parameters) -> parameters[1] to parameters[2] }
        }
    }

    private class RecordingLookup(var result: Map<Long, BackupPullRequestInfo>?) : BackupPullRequestLookup {
        data class Call(val ids: List<Long>, val refetch: Set<Long>)

        val calls = mutableListOf<Call>()

        override suspend fun lookup(
            workspace: String,
            repoSlug: String,
            pullRequestIds: Collection<Long>,
            refetch: Set<Long>
        ): Map<Long, BackupPullRequestInfo>? {
            calls += Call(ids = pullRequestIds.toList(), refetch = refetch)
            return result
        }
    }

    private class RecordingNotifier : RebaseBackupPruneNotifier {
        val calls = mutableListOf<Triple<Path, String, List<Long>>>()

        override fun notifyPruned(root: Path, repoSlug: String, pullRequestIds: List<Long>) {
            calls += Triple(root, repoSlug, pullRequestIds)
        }
    }

    private fun entry(id: Long, key: Long, wip: Boolean = false): RebaseBackupEntry {
        val headRef = "refs/diffy/backups/pr-$id/$key"
        return RebaseBackupEntry(
            pullRequestId = id,
            createdAt = Instant.fromEpochMilliseconds(key),
            headRef = headRef,
            headHash = "a".repeat(40),
            wipRef = if (wip) "$headRef-wip" else null,
            wipHash = if (wip) "b".repeat(40) else null
        )
    }

    private fun clone(remoteUrl: String = "git@bitbucket.org:example-workspace/example-repo.git"): Path {
        val root = temp.resolve("repo")
        val gitDir = Files.createDirectories(root.resolve(".git"))
        Files.writeString(
            gitDir.resolve("config"),
            "[core]\n\trepositoryformatversion = 0\n[remote \"origin\"]\n\turl = $remoteUrl\n"
        )
        return root
    }

    private fun pruner(runner: RecordingRunner, lookup: RecordingLookup, notifier: RecordingNotifier = RecordingNotifier()): RebaseBackupPruner {
        return RebaseBackupPruner(
            gitRunner = runner,
            pullRequestLookup = lookup,
            notifier = notifier,
            clock = { now }
        )
    }

    @Test
    fun `reconcile - should delete the head and wip refs of a merged pull request`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            val lookup = RecordingLookup(
                result = mapOf(
                    7L to BackupPullRequestInfo(state = PullRequestState.Merged, sourceBranch = "feature/x"),
                    8L to BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/y")
                )
            )
            val notifier = RecordingNotifier()
            val backups = listOf(entry(id = 7, key = 100, wip = true), entry(id = 8, key = 150))

            // WHEN
            val outcome = pruner(runner = runner, lookup = lookup, notifier = notifier).reconcile(root = root, backups = backups)

            // THEN
            assertSoftly {
                runner.deletedRefs() shouldContainExactly listOf(
                    "refs/diffy/backups/pr-7/100" to "a".repeat(40),
                    "refs/diffy/backups/pr-7/100-wip" to "b".repeat(40)
                )
                outcome.deletedPullRequestIds shouldContainExactly listOf(7)
                outcome.openSourceBranches shouldBe mapOf(8L to "feature/y")
                notifier.calls shouldContainExactly listOf(Triple(root, "example-repo", listOf(7L)))
            }
        }
    }

    @Test
    fun `reconcile - should delete the backups of a declined pull request`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            val lookup = RecordingLookup(
                result = mapOf(7L to BackupPullRequestInfo(state = PullRequestState.Declined, sourceBranch = "feature/x"))
            )

            // WHEN
            val outcome = pruner(runner = runner, lookup = lookup).reconcile(
                root = root,
                backups = listOf(entry(id = 7, key = 100))
            )

            // THEN
            assertSoftly {
                outcome.deletedPullRequestIds shouldContainExactly listOf(7)
                runner.deletedRefs() shouldContainExactly listOf("refs/diffy/backups/pr-7/100" to "a".repeat(40))
            }
        }
    }

    @Test
    fun `reconcile - should not refetch a pull request within the interval`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            val lookup = RecordingLookup(
                result = mapOf(7L to BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/x"))
            )
            val pruner = pruner(runner = runner, lookup = lookup)
            val backups = listOf(entry(id = 7, key = 100))

            // WHEN
            pruner.reconcile(root = root, backups = backups)
            pruner.reconcile(root = root, backups = backups)

            // THEN
            lookup.calls.map { call -> call.refetch } shouldContainExactly listOf(setOf(7L), emptySet())
        }
    }

    @Test
    fun `reconcile - should refetch after the interval`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            val lookup = RecordingLookup(
                result = mapOf(7L to BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/x"))
            )
            val pruner = pruner(runner = runner, lookup = lookup)
            val backups = listOf(entry(id = 7, key = 100))

            // WHEN
            pruner.reconcile(root = root, backups = backups)
            now += 31.minutes
            pruner.reconcile(root = root, backups = backups)

            // THEN
            lookup.calls.map { call -> call.refetch } shouldContainExactly listOf(setOf(7L), setOf(7L))
        }
    }

    @Test
    fun `reconcile - should cap the lookups per pass`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            val lookup = RecordingLookup(result = emptyMap())
            val backups = (1L..12L).map { id -> entry(id = id, key = 100) }

            // WHEN
            pruner(runner = runner, lookup = lookup).reconcile(root = root, backups = backups)

            // THEN
            assertSoftly {
                lookup.calls.single().ids shouldContainExactlyInAnyOrder (1L..12L).toList()
                lookup.calls.single().refetch shouldContainExactly (1L..10L).toSet()
            }
        }
    }

    @Test
    fun `reconcile - should delete nothing when the lookup has no credentials`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            val notifier = RecordingNotifier()

            // WHEN
            val outcome = pruner(runner = runner, lookup = RecordingLookup(result = null), notifier = notifier)
                .reconcile(root = root, backups = listOf(entry(id = 7, key = 100)))

            // THEN
            assertSoftly {
                outcome shouldBe RebaseBackupPruneOutcome.EMPTY
                runner.deletedRefs().shouldBeEmpty()
                notifier.calls.shouldBeEmpty()
            }
        }
    }

    @Test
    fun `reconcile - should skip a repository whose origin is not Bitbucket`() {
        runBlocking {
            // GIVEN
            val root = clone(remoteUrl = "git@github.com:example-workspace/example-repo.git")
            val runner = RecordingRunner()
            val lookup = RecordingLookup(result = emptyMap())

            // WHEN
            val outcome = pruner(runner = runner, lookup = lookup)
                .reconcile(root = root, backups = listOf(entry(id = 7, key = 100)))

            // THEN
            assertSoftly {
                outcome shouldBe RebaseBackupPruneOutcome.EMPTY
                lookup.calls.shouldBeEmpty()
                runner.calls.shouldBeEmpty()
            }
        }
    }

    @Test
    fun `reconcile - should throttle the same pull request number separately per repository`() {
        runBlocking {
            // GIVEN
            val first = clone()
            val second = temp.resolve("other")
            val secondGit = Files.createDirectories(second.resolve(".git"))
            Files.writeString(
                secondGit.resolve("config"),
                "[remote \"origin\"]\n\turl = git@bitbucket.org:example-workspace/other-repo.git\n"
            )
            val runner = RecordingRunner()
            val lookup = RecordingLookup(
                result = mapOf(7L to BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/x"))
            )
            val pruner = pruner(runner = runner, lookup = lookup)
            val backups = listOf(entry(id = 7, key = 100))

            // WHEN
            pruner.reconcile(root = first, backups = backups)
            pruner.reconcile(root = second, backups = backups)

            // THEN
            lookup.calls.map { call -> call.refetch } shouldContainExactly listOf(setOf(7L), setOf(7L))
        }
    }

    @Test
    fun `reconcile - should list refs itself when no backups are passed`() {
        runBlocking {
            // GIVEN
            val root = clone()
            val runner = RecordingRunner()
            runner.forEachRefOutput = "refs/diffy/backups/pr-7/100\u0000${"a".repeat(40)}"
            val lookup = RecordingLookup(
                result = mapOf(7L to BackupPullRequestInfo(state = PullRequestState.Merged, sourceBranch = "feature/x"))
            )

            // WHEN
            val outcome = pruner(runner = runner, lookup = lookup).reconcile(root = root)

            // THEN
            assertSoftly {
                outcome.deletedPullRequestIds shouldContainExactly listOf(7)
                runner.deletedRefs() shouldContainExactly listOf("refs/diffy/backups/pr-7/100" to "a".repeat(40))
            }
        }
    }
}