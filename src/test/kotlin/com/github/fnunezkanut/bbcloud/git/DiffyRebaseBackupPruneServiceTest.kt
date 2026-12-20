package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class DiffyRebaseBackupPruneServiceTest {
    @TempDir
    lateinit var temp: Path

    private class Runner(private val refsByRoot: Map<Path, String>, private val commonDirs: Map<Path, Path>) : GitCommandRunner {
        val listedRoots = mutableListOf<Path>()

        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            return when (command) {
                GitCommand.REV_PARSE -> {
                    val commonDir = commonDirs[workingDir]
                    if (commonDir == null) {
                        GitCommandResult(success = false, combinedOutput = "no common dir")
                    } else {
                        GitCommandResult(success = true, combinedOutput = commonDir.toString())
                    }
                }
                GitCommand.FOR_EACH_REF -> {
                    listedRoots.add(workingDir)
                    GitCommandResult(success = true, combinedOutput = refsByRoot[workingDir].orEmpty())
                }
                GitCommand.UPDATE_REF -> {
                    GitCommandResult(success = true, combinedOutput = "")
                }
                else -> {
                    GitCommandResult(success = false, combinedOutput = "unexpected $command")
                }
            }
        }
    }

    private fun clone(name: String): Path {
        val root = temp.resolve(name)
        val gitDir = Files.createDirectories(root.resolve(".git"))
        Files.writeString(
            gitDir.resolve("config"),
            "[remote \"origin\"]\n\turl = git@bitbucket.org:example-workspace/example-repo.git\n"
        )
        return root
    }

    private fun refLine(id: Long, key: Long): String {
        return "refs/diffy/backups/pr-$id/$key\u0000${"a".repeat(40)}"
    }

    private fun mergedLookup(): BackupPullRequestLookup {
        return BackupPullRequestLookup { _, _, ids, _ ->
            ids.associateWith { id -> BackupPullRequestInfo(state = PullRequestState.Merged, sourceBranch = "feature/$id") }
        }
    }

    private fun openLookup(): BackupPullRequestLookup {
        return BackupPullRequestLookup { _, _, ids, _ ->
            ids.associateWith { id -> BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/$id") }
        }
    }

    private fun service(
        scope: CoroutineScope,
        roots: Map<String, Path>,
        openRoots: List<Path>,
        runner: Runner,
        lookup: BackupPullRequestLookup
    ): DiffyRebaseBackupPruneService {
        val pruner = RebaseBackupPruner(
            gitRunner = runner,
            pullRequestLookup = lookup,
            notifier = RebaseBackupPruneNotifier { _, _, _ -> },
            clock = { Instant.fromEpochSeconds(0) }
        )
        return DiffyRebaseBackupPruneService(coroutineScope = scope).apply {
            cloneResolver = WatchedCloneResolver { slug -> roots[slug] }
            watchedSlugs = { roots.keys.toList() }
            this.openRoots = { openRoots }
            ioContext = Dispatchers.Unconfined
            prunerOverride = pruner
        }
    }

    @Test
    fun `runPass - should reconcile a shared common git directory once`() {
        runBlocking {
            // GIVEN
            val clone = clone("clone")
            val worktree = clone("worktree")
            val commonDir = clone.resolve(".git")
            val runner = Runner(
                refsByRoot = mapOf(clone to refLine(id = 7, key = 100)),
                commonDirs = mapOf(clone to commonDir, worktree to commonDir)
            )
            val service = service(
                scope = CoroutineScope(Dispatchers.Unconfined),
                roots = mapOf("repo" to clone),
                openRoots = listOf(worktree),
                runner = runner,
                lookup = openLookup()
            )

            // WHEN
            service.runPass()

            // THEN
            runner.listedRoots shouldContainExactly listOf(clone)
        }
    }

    @Test
    fun `runPass - should continue with the next clone when one fails`() {
        runBlocking {
            // GIVEN
            val first = clone("first")
            val second = clone("second")
            val runner = Runner(
                refsByRoot = mapOf(
                    first to refLine(id = 7, key = 100),
                    second to refLine(id = 8, key = 100)
                ),
                commonDirs = mapOf(first to first.resolve(".git"), second to second.resolve(".git"))
            )
            val lookedUp = mutableListOf<Long>()
            val lookup = BackupPullRequestLookup { _, _, ids, _ ->
                if (ids.contains(7)) {
                    error("boom")
                }
                lookedUp += ids
                ids.associateWith { id -> BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/$id") }
            }
            val service = service(
                scope = CoroutineScope(Dispatchers.Unconfined),
                roots = mapOf("first" to first, "second" to second),
                openRoots = emptyList(),
                runner = runner,
                lookup = lookup
            )

            // WHEN
            service.runPass()

            // THEN
            runner.listedRoots shouldContainExactly listOf(first, second)
            lookedUp shouldContainExactly listOf(8L)
        }
    }

    @Test
    fun `runPass - should emit after deleting backups`() {
        runBlocking {
            // GIVEN
            val clone = clone("clone")
            val runner = Runner(
                refsByRoot = mapOf(clone to refLine(id = 7, key = 100)),
                commonDirs = mapOf(clone to clone.resolve(".git"))
            )
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val service = service(
                scope = scope,
                roots = mapOf("repo" to clone),
                openRoots = emptyList(),
                runner = runner,
                lookup = mergedLookup()
            )
            val events = mutableListOf<Unit>()
            val job = scope.launch(Dispatchers.Unconfined) { service.prunedEvents.collect { event -> events.add(event) } }

            // WHEN
            service.runPass()

            // THEN
            events.size shouldBe 1
            job.cancel()
        }
    }

    @Test
    fun `reconcile - should return the outcome of the caller's backups`() {
        runBlocking {
            // GIVEN
            val clone = clone("clone")
            val runner = Runner(refsByRoot = emptyMap(), commonDirs = mapOf(clone to clone.resolve(".git")))
            val service = service(
                scope = CoroutineScope(Dispatchers.Unconfined),
                roots = emptyMap(),
                openRoots = emptyList(),
                runner = runner,
                lookup = openLookup()
            )
            val backup = RebaseBackupEntry(
                pullRequestId = 7,
                createdAt = Instant.fromEpochMilliseconds(100),
                headRef = "refs/diffy/backups/pr-7/100",
                headHash = "a".repeat(40),
                wipRef = null,
                wipHash = null
            )

            // WHEN
            val outcome = service.reconcile(root = clone, backups = listOf(backup))

            // THEN
            assertSoftly {
                outcome.deletedPullRequestIds shouldContainExactly emptyList()
                outcome.openSourceBranches shouldBe mapOf(7L to "feature/7")
                runner.listedRoots shouldContainExactly emptyList()
            }
        }
    }
}