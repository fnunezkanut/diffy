package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import kotlinx.coroutines.CancellationException
import java.nio.file.Path
import kotlin.time.TimeSource

/**
 * Merges the latest remote destination branch into a pull request work tree and pushes the result, which is what
 * Bitbucket's "Sync now" does. Git runs through the [GitCommandRunner] seam, so the decisions are unit-testable.
 *
 * All functions block and must be called on [kotlinx.coroutines.Dispatchers.IO]. The engine never force-pushes, never
 * resets a branch and never touches a work tree that has uncommitted changes.
 */
class PrDestinationMergeEngine(
    private val gitRunner: GitCommandRunner = PlatformGitCommandRunner(),
    private val syncEngine: PrBranchSyncEngine = PrBranchSyncEngine(gitRunner = gitRunner)
) {
    /**
     * Whether merging [theirsRevision] into [oursRevision] would conflict, using `git merge-tree --write-tree`.
     *
     * The command only writes tree objects, never the index or the work tree. It runs in the background because it
     * needs no credentials. Git older than 2.38 rejects `--write-tree` and yields [MergeConflictCheckResult.Unknown].
     */
    fun checkConflicts(project: Project?, root: Path, oursRevision: String, theirsRevision: String): MergeConflictCheckResult {
        if (oursRevision.isBlank() || theirsRevision.isBlank()) {
            return MergeConflictCheckResult.Unknown
        }
        return try {
            val started = TimeSource.Monotonic.markNow()
            val result = gitRunner.run(
                project = project,
                workingDir = root,
                command = GitCommand.MERGE_TREE,
                parameters = listOf("--write-tree", "--no-messages", "--name-only", oursRevision, theirsRevision),
                background = true
            )
            val elapsed = started.elapsedNow().inWholeMilliseconds
            val check = mergeConflictCheckResultOf(exitCode = result.exitCode)
            LOG.debug(
                "Merge check ${short(oursRevision)}..${short(theirsRevision)} finished: " +
                    "exitCode=${result.exitCode}, result=$check in ${elapsed}ms"
            )
            check
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Merge check ${short(oursRevision)}..${short(theirsRevision)} failed", exception)
            MergeConflictCheckResult.Unknown
        }
    }

    /**
     * Fetches both pull request branches, merges the remote [destinationBranch] tip into the work tree branch and
     * pushes the result to `<remote>/<sourceBranch>` with a normal push. Returns at the first problem.
     */
    fun mergeAndPush(project: Project, root: Path, remoteName: String, remoteUrl: String?, sourceBranch: String, destinationBranch: String): SyncNowOutcome {
        val source = GitBranchNames.normalize(branchName = sourceBranch, remoteName = remoteName)
        val destination = GitBranchNames.normalize(branchName = destinationBranch, remoteName = remoteName)
        return try {
            val destinationFetched = syncEngine.fetch(
                project = project,
                prWorktreePath = root,
                remoteName = remoteName,
                remoteUrl = remoteUrl,
                branches = listOf(destination)
            )
            // Fetch the branches one at a time: PrBranchSyncEngine.fetch reports success when any one of several
            // refspecs succeeds, and a stale destination must never be merged just because the source was fetched.
            val sourceFetched = destinationFetched && syncEngine.fetch(
                project = project,
                prWorktreePath = root,
                remoteName = remoteName,
                remoteUrl = remoteUrl,
                branches = listOf(source)
            )
            if (!sourceFetched) {
                LOG.info("Sync now stopped: fetching $source and $destination failed")
                return SyncNowOutcome.FetchFailed
            }
            val branch = run(
                project = project,
                root = root,
                step = "current branch",
                command = GitCommand.REV_PARSE,
                parameters = listOf("--abbrev-ref", "HEAD")
            )
            val currentBranch = if (branch.success) outputLine(result = branch) else null
            if (!branch.success || currentBranch == null || currentBranch == "HEAD") {
                LOG.info("Sync now stopped: the work tree is not on a branch")
                return SyncNowOutcome.NotReady(SyncNowBlockReason.DetachedHead)
            }
            val status = run(
                project = project,
                root = root,
                step = "status",
                command = GitCommand.STATUS,
                parameters = listOf("--porcelain", "--untracked-files=normal")
            )
            if (!status.success) {
                LOG.info("Sync now stopped: git status failed")
                return SyncNowOutcome.CheckFailed
            }
            if (GitStatusOutput.hasUncommittedChanges(GitCommandOutput.withoutCommandLine(status.combinedOutput))) {
                LOG.info("Sync now stopped: the work tree has uncommitted changes")
                return SyncNowOutcome.NotReady(SyncNowBlockReason.UncommittedChanges)
            }
            val head = revision(project = project, root = root, ref = "HEAD", step = "head")
            val remoteSource = revision(
                project = project,
                root = root,
                ref = "refs/remotes/$remoteName/$source",
                step = "remote source"
            )
            val remoteDestination = revision(
                project = project,
                root = root,
                ref = "refs/remotes/$remoteName/$destination",
                step = "remote destination"
            )
            if (head == null || remoteSource == null || remoteDestination == null) {
                LOG.info("Sync now stopped: a pull request branch revision is unknown")
                return SyncNowOutcome.CheckFailed
            }
            if (!head.equals(remoteSource, ignoreCase = true)) {
                LOG.info("Sync now stopped: the work tree branch $currentBranch is not in sync with $remoteName/$source")
                return SyncNowOutcome.NotReady(SyncNowBlockReason.BranchNotInSyncWithRemote)
            }
            if (isAncestor(project = project, root = root, ancestor = remoteDestination, descendant = head)) {
                LOG.info("Sync now stopped: the work tree already has $remoteName/$destination")
                return SyncNowOutcome.AlreadyUpToDate
            }
            val mergeCheck = checkConflicts(
                project = project,
                root = root,
                oursRevision = head,
                theirsRevision = remoteDestination
            )
            if (mergeCheck == MergeConflictCheckResult.Conflicts) {
                LOG.info("Sync now stopped: $remoteName/$destination conflicts with $currentBranch")
                return SyncNowOutcome.Conflicts
            }
            if (mergeCheck == MergeConflictCheckResult.Unknown) {
                LOG.info("Sync now stopped: the merge check could not decide")
                return SyncNowOutcome.CheckFailed
            }
            val mergeMessage = "Merged $destination into $source"
            val merge = run(
                project = project,
                root = root,
                step = "merge",
                command = GitCommand.MERGE,
                parameters = listOf("--no-edit", "--ff", "--no-autostash", "-m", mergeMessage, remoteDestination)
            )
            if (!merge.success) {
                val mergeHead = run(
                    project = project,
                    root = root,
                    step = "merge head",
                    command = GitCommand.REV_PARSE,
                    parameters = listOf("-q", "--verify", "MERGE_HEAD")
                )
                val aborted = if (mergeHead.success) {
                    val abort = run(
                        project = project,
                        root = root,
                        step = "merge abort",
                        command = GitCommand.MERGE,
                        parameters = listOf("--abort")
                    )
                    abort.success
                } else {
                    false
                }
                LOG.info("Sync now merge failed (aborted=$aborted)")
                return SyncNowOutcome.MergeFailed(gitMessage = outputLine(result = merge), aborted = aborted)
            }
            val push = run(
                project = project,
                root = root,
                step = "push",
                command = GitCommand.PUSH,
                parameters = listOf(remoteName, "HEAD:refs/heads/$source"),
                remoteUrl = remoteUrl
            )
            if (!push.success) {
                LOG.info("Sync now push failed after the merge")
                return SyncNowOutcome.PushFailed(gitMessage = outputLine(result = push))
            }
            val pushedHead = revision(project = project, root = root, ref = "HEAD", step = "pushed head")
            LOG.info("Sync now merged $remoteName/$destination into $currentBranch and pushed it")
            SyncNowOutcome.Pushed(headRevision = pushedHead ?: head)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Sync now failed unexpectedly", exception)
            SyncNowOutcome.CheckFailed
        }
    }

    private fun revision(project: Project, root: Path, ref: String, step: String): String? {
        val result = run(
            project = project,
            root = root,
            step = step,
            command = GitCommand.REV_PARSE,
            parameters = listOf("--verify", "$ref^{commit}")
        )
        if (!result.success) {
            return null
        }
        return outputLine(result = result)
    }

    private fun isAncestor(project: Project, root: Path, ancestor: String, descendant: String): Boolean {
        if (ancestor.equals(descendant, ignoreCase = true)) {
            return true
        }
        val result = run(
            project = project,
            root = root,
            step = "ancestor",
            command = GitCommand.MERGE_BASE,
            parameters = listOf("--is-ancestor", ancestor, descendant)
        )
        return result.success
    }

    private fun outputLine(result: GitCommandResult): String? {
        return GitCommandOutput.lastOutputLine(result.combinedOutput)?.takeIf { line -> line.isNotBlank() }
    }

    private fun run(
        project: Project,
        root: Path,
        step: String,
        command: GitCommand,
        parameters: List<String>,
        remoteUrl: String? = null,
        background: Boolean = false
    ): GitCommandResult {
        val started = TimeSource.Monotonic.markNow()
        val result = gitRunner.run(
            project = project,
            workingDir = root,
            command = command,
            parameters = parameters,
            remoteUrl = remoteUrl,
            background = background
        )
        val elapsed = started.elapsedNow().inWholeMilliseconds
        LOG.debug("Sync now step '$step': success=${result.success}, exitCode=${result.exitCode} in ${elapsed}ms")
        return result
    }

    private fun short(revision: String): String {
        return revision.take(SHORT_REVISION_LENGTH)
    }

    companion object {
        private val LOG = logger<PrDestinationMergeEngine>()
        private const val SHORT_REVISION_LENGTH = 8
    }
}