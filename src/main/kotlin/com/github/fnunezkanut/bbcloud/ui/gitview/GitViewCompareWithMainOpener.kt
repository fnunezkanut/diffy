package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.FileLineCount
import com.github.fnunezkanut.bbcloud.git.GitNumstatParser
import com.github.fnunezkanut.bbcloud.ui.main.rowsInTreeOrder
import com.github.fnunezkanut.bbcloud.ui.main.toFileChangeRows
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.util.concurrency.annotations.RequiresEdt
import git4idea.changes.GitChangeUtils
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryManager
import java.nio.file.Path
import kotlin.time.TimeSource

/**
 * Loads the files a comparison changed and hands them to the Branch Comparison tool window, which shows them on the
 * left and opens the first file's diff in the editor. The diffs carry [com.github.fnunezkanut.bbcloud.ui.diffmain.DiffAgainstMainOpener.DIFF_AGAINST_MAIN_KEY],
 * so the pull request bars stay out of them.
 */
internal class GitViewCompareWithMainOpener(private val project: Project, private val root: Path) {
    /**
     * The changes between [baseHash] (left) and [target] (right), or null when Git4Idea has no repository for the
     * root or git fails. Blocking; call on [kotlinx.coroutines.Dispatchers.IO].
     */
    fun loadChanges(baseHash: String, target: CompareWithMainTarget, mode: CompareWithMainMode): List<Change>? {
        val repository = repository()
        if (repository == null) {
            LOG.info("Visual Git compare with main: no Git4Idea repository for the root")
            return null
        }
        val changes = GitChangeUtils.getDiff(repository, baseHash, target.commitHash, true) ?: return null
        LOG.debug("Visual Git compare with main: loaded ${changes.size} file(s) for mode=$mode")
        return changes.toList()
    }

    /**
     * The added and removed line counts between [baseHash] (left) and [targetHash] (right), keyed by the normalized
     * repository-relative path. Returns an empty map when git fails, so the file tree simply shows no line badges.
     * Blocking; call on [kotlinx.coroutines.Dispatchers.IO].
     */
    fun loadLineCounts(baseHash: String, targetHash: String): Map<String, FileLineCount> {
        val repository = repository() ?: return emptyMap()
        return try {
            val handler = GitLineHandler(project, repository.root, GitCommand.DIFF).apply {
                addParameters("--numstat", baseHash, targetHash)
            }
            val commandLine = handler.printableCommandLine()
            LOG.debug("Running $commandLine")
            val started = TimeSource.Monotonic.markNow()
            val result = Git.getInstance().runCommand(handler)
            LOG.debug(
                "Finished $commandLine: exitCode=${result.exitCode} in " +
                    "${started.elapsedNow().inWholeMilliseconds} ms"
            )
            if (!result.success()) {
                LOG.debug("git diff --numstat failed for a Visual Git comparison: exitCode=${result.exitCode}")
                return emptyMap()
            }
            val counts = GitNumstatParser.perFile(result.output)
            LOG.debug("Loaded ${counts.size} per-file line count(s) for a Visual Git comparison")
            counts
        } catch (exception: Exception) {
            LOG.debug("git diff --numstat failed for a Visual Git comparison", exception)
            emptyMap()
        }
    }

    /**
     * Builds the comparison model in tree order and shows it in the Branch Comparison tool window. Must be called on
     * the EDT.
     */
    @RequiresEdt
    fun show(
        main: MainBranchResolution.Found,
        target: CompareWithMainTarget,
        mode: CompareWithMainMode,
        baseHash: String,
        changes: List<Change>,
        lineCounts: Map<String, FileLineCount>,
        rerun: GitViewBranchComparisonRunner
    ) {
        val rows = toFileChangeRows(
            changes = changes,
            commentCounts = null,
            projectBasePath = root.toString()
        )
        val orderedChanges = rowsInTreeOrder(rows).map { row -> changes[row.changeId] }
        val comparison = GitViewBranchComparison(
            root = root,
            target = target,
            mode = mode,
            baseHash = baseHash,
            changes = orderedChanges,
            fileLineCounts = lineCounts,
            sideTitles = compareSideTitles(
                mainShortName = main.ref.shortName,
                baseHash = baseHash,
                mode = mode,
                target = target,
                message = { key, params -> DiffyBundle.message(key, *params.toTypedArray()) }
            ),
            tabTitle = DiffyBundle.message(compareTabTitleKey(mode = mode), target.label, main.name),
            header = DiffyBundle.message(compareHeaderKey(mode = mode), changes.size, target.label, main.name)
        )
        GitViewBranchComparisonToolWindowService.getInstance(project).show(comparison = comparison, runner = rerun)
    }

    private fun repository(): GitRepository? {
        return GitRepositoryManager.getInstance(project).repositories
            .firstOrNull { candidate -> candidate.root.toNioPath() == root }
    }

    companion object {
        private val LOG = logger<GitViewCompareWithMainOpener>()
    }
}