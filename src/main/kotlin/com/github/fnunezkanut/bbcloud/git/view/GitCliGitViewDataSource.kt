package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandOutput
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.WorktreeListOutput
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * The production [GitViewDataSource]. Reads run as plain git processes through [processRunner]. Writes (stage,
 * unstage, prune) run through [writeRunner] with the [project], so git4idea's handler runs them and the IDE notices
 * the index change.
 */
class GitCliGitViewDataSource(
    private val project: Project?,
    private val root: Path,
    private val processRunner: GitViewProcessRunner,
    private val writeRunner: GitCommandRunner,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : GitViewDataSource {
    override suspend fun loadCommits(
        scope: HistoryScope,
        order: HistoryOrder,
        limit: Int,
        skip: Int,
        remoteNames: List<String>
    ): GitViewResult<List<GitLogCommit>> {
        val arguments = logArguments(scope = scope, order = order, limit = limit, skip = skip)
        return read(arguments = arguments) { output -> GitLogOutputParser.parse(output = output.stdoutText, remoteNames = remoteNames) }
    }

    override suspend fun loadRemoteNames(): GitViewResult<List<String>> {
        return read(arguments = listOf("remote")) { output ->
            output.stdoutText.lines().map { line -> line.trim() }.filter { line -> line.isNotEmpty() }
        }
    }

    override suspend fun loadRefs(remoteNames: List<String>): GitViewResult<List<GitRefEntry>> {
        val arguments = listOf("for-each-ref", "--format=${GitRefsOutputParser.FORMAT}", "refs/heads", "refs/remotes", "refs/tags")
        return read(arguments = arguments) { output -> GitRefsOutputParser.parse(output = output.stdoutText, remoteNames = remoteNames) }
    }

    override suspend fun loadStashes(): GitViewResult<List<GitStashEntry>> {
        return read(arguments = listOf("stash", "list", "--format=${GitStashListParser.FORMAT}")) { output ->
            GitStashListParser.parse(output = output.stdoutText)
        }
    }

    override suspend fun loadStatus(): GitViewResult<GitStatusSnapshot> {
        return read(arguments = listOf("status") + GitStatusPorcelainV2Parser.ARGUMENTS) { output ->
            GitStatusPorcelainV2Parser.parse(output = output.stdoutText)
        }
    }

    override suspend fun loadWorktrees(): GitViewResult<List<WorktreeEntry>> {
        return read(arguments = listOf("worktree", "list", "--porcelain")) { output ->
            WorktreeListOutput.entries(porcelainOutput = output.stdoutText)
        }
    }

    override suspend fun loadFileContent(revision: String, path: String): GitViewResult<ByteArray?> {
        return withContext(ioDispatcher) {
            val output = processRunner.run(workingDir = root, arguments = listOf("show", "$revision:$path"))
            when {
                output.success -> GitViewResult.Success(value = output.stdout)
                // Exit code 128 is git's "path does not exist in that revision" (also for a missing HEAD).
                output.exitCode == MISSING_OBJECT_EXIT_CODE -> GitViewResult.Success(value = null)
                else -> failure(command = "show", output = output)
            }
        }
    }

    override suspend fun stage(paths: List<String>): GitViewResult<Unit> {
        return write(command = GitCommand.ADD, prefix = listOf("-A", "--"), paths = paths)
    }

    override suspend fun unstage(paths: List<String>, isInitialRepository: Boolean): GitViewResult<Unit> {
        return if (isInitialRepository) {
            write(command = GitCommand.RM, prefix = listOf("--cached", "-r", "-q", "--"), paths = paths)
        } else {
            write(command = GitCommand.RESTORE, prefix = listOf("--staged", "--"), paths = paths)
        }
    }

    override suspend fun pruneWorktrees(): GitViewResult<Unit> {
        return withContext(ioDispatcher) {
            val result = writeRunner.run(project = project, workingDir = root, command = GitCommand.WORKTREE, parameters = listOf("prune"))
            if (result.success) {
                GitViewResult.Success(value = Unit)
            } else {
                LOG.debug("git worktree prune failed")
                GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
            }
        }
    }

    private suspend fun <T> read(arguments: List<String>, parse: (GitProcessOutput) -> T): GitViewResult<T> {
        return withContext(ioDispatcher) {
            val output = processRunner.run(workingDir = root, arguments = arguments)
            if (output.success) {
                GitViewResult.Success(value = parse(output))
            } else {
                failure(command = arguments.first(), output = output)
            }
        }
    }

    /** Splits [paths] into chunks so a large selection stays under the command line length limit. */
    private suspend fun write(command: GitCommand, prefix: List<String>, paths: List<String>): GitViewResult<Unit> {
        if (paths.isEmpty()) {
            return GitViewResult.Success(value = Unit)
        }
        return withContext(ioDispatcher) {
            for (chunk in paths.chunked(MAX_PATHS_PER_COMMAND)) {
                val result = writeRunner.run(project = project, workingDir = root, command = command, parameters = prefix + chunk)
                if (!result.success) {
                    LOG.debug("git ${command.name()} failed for ${chunk.size} paths")
                    return@withContext GitViewResult.Failure(message = GitCommandOutput.lastOutputLine(result.combinedOutput).orEmpty())
                }
            }
            GitViewResult.Success(value = Unit)
        }
    }

    private fun failure(command: String, output: GitProcessOutput): GitViewResult.Failure {
        LOG.debug("git $command failed: exitCode=${output.exitCode}, timedOut=${output.timedOut}")
        val message = if (output.timedOut) {
            "git $command timed out"
        } else {
            output.stderr.lineSequence().map { line -> line.trim() }.lastOrNull { line -> line.isNotEmpty() } ?: "git $command failed"
        }
        return GitViewResult.Failure(message = message)
    }

    companion object {
        private val LOG = logger<GitCliGitViewDataSource>()
        internal const val MAX_PATHS_PER_COMMAND = 200
        private const val MISSING_OBJECT_EXIT_CODE = 128

        /** The `git log` arguments for a scope and order. Stash refs are excluded from `--all`. */
        internal fun logArguments(scope: HistoryScope, order: HistoryOrder, limit: Int, skip: Int): List<String> {
            val refs = when (scope) {
                is HistoryScope.AllBranches -> if (scope.includeRemotes) {
                    listOf("--exclude=refs/stash", "--all")
                } else {
                    listOf("--branches", "--tags", "HEAD")
                }
                HistoryScope.CurrentBranch -> listOf("HEAD")
            }
            val orderArgument = when (order) {
                HistoryOrder.DATE -> "--date-order"
                HistoryOrder.ANCESTOR -> "--topo-order"
            }
            return listOf("log") + refs + listOf(
                orderArgument,
                "--max-count=$limit",
                "--skip=$skip",
                "--decorate=full",
                "--format=${GitLogOutputParser.FORMAT}"
            )
        }
    }
}