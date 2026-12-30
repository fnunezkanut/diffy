package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.git.view.GitCliGitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewProcessRunner
import com.github.fnunezkanut.bbcloud.git.view.PlatformGitViewProcessRunner
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Reads the changes a pull request from a source into a destination branch would hold, with read-only git commands.
 * The diff uses three dots, so only the changes of the source branch show, like the pull request. Neither the diff nor
 * the commit subjects are logged.
 */
class PullRequestBranchChangesReader(
    private val processRunner: GitViewProcessRunner = PlatformGitViewProcessRunner(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** The changes, or null when a branch does not resolve or a git command fails. */
    suspend fun read(worktreePath: Path, sourceBranch: String, destinationBranch: String, maxDiffBytes: Int): PullRequestBranchChanges? {
        return withContext(ioDispatcher) {
            val destination = resolve(worktreePath = worktreePath, branch = destinationBranch)
            val source = resolve(worktreePath = worktreePath, branch = sourceBranch)
            if (destination == null || source == null) {
                LOG.debug("A pull request branch did not resolve to a git ref")
                return@withContext null
            }
            val range = "$destination...$source"
            val names = processRunner.run(
                workingDir = worktreePath,
                arguments = listOf("diff", "--name-status", "--no-color", "--no-ext-diff", "--no-textconv", "-M", range)
            )
            val diff = processRunner.run(
                workingDir = worktreePath,
                arguments = listOf("diff", "--no-color", "--no-ext-diff", "--no-textconv", "-M", "--unified=3", range)
            )
            if (!names.success || !diff.success) {
                LOG.debug("Reading the pull request changes failed: namesExit=${names.exitCode}, diffExit=${diff.exitCode}")
                return@withContext null
            }
            val log = processRunner.run(
                workingDir = worktreePath,
                arguments = listOf("log", "--no-merges", "--format=%s", "--max-count=$MAX_COMMITS", "$destination..$source")
            )
            val commits = if (log.success) log.stdoutText else ""
            val (text, truncated) = GitCliGitViewDataSource.truncateAtLine(bytes = diff.stdout, maxBytes = maxDiffBytes)
            val files = names.stdoutText
            LOG.debug(
                "Read the pull request changes: files=${files.lines().count { line -> line.isNotBlank() }}, " +
                    "diffBytes=${diff.stdout.size}, truncated=$truncated"
            )
            PullRequestBranchChanges(commits = commits, files = files, diff = text, diffTruncated = truncated)
        }
    }

    private fun resolve(worktreePath: Path, branch: String): String? {
        for (candidate in GitBranchRefCandidates.candidates(branchName = branch, preferRemote = true)) {
            val output = processRunner.run(
                workingDir = worktreePath,
                arguments = listOf("rev-parse", "--verify", "--quiet", "$candidate^{commit}")
            )
            if (output.success) {
                return candidate
            }
        }
        return null
    }

    private companion object {
        val LOG = logger<PullRequestBranchChangesReader>()
        const val MAX_COMMITS = 50
    }
}