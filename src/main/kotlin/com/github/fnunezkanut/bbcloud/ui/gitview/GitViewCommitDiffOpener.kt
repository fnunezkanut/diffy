package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitCommitFile
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFileStatus
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffAction
import com.intellij.vcsUtil.VcsUtil
import git4idea.GitContentRevision
import git4idea.GitRevisionNumber
import java.nio.file.Path

/**
 * Opens the IntelliJ diff of one file of a commit (its first parent against the commit) as a chain of every file of
 * the commit, so the previous and next buttons of the diff walk the list. A root commit has no first parent, so every
 * file shows as new.
 */
internal object GitViewCommitDiffOpener {
    /**
     * Opens the diff of [selectedPath]. Must be called on the EDT. Returns false when the file has no diff, such as a
     * type change, so the caller can skip it.
     */
    fun open(project: Project, root: Path, commit: GitLogCommit, files: List<GitCommitFile>, selectedPath: String): Boolean {
        val chain = diffChain(
            entries = files,
            selectedPath = selectedPath,
            pathOf = { file -> file.path },
            itemFor = { file -> changeFor(project = project, root = root, commit = commit, file = file) }
        )
        if (chain == null) {
            LOG.info("Cannot open the Visual Git commit diff: the selected file has no diff")
            return false
        }
        return try {
            ShowDiffAction.showDiffForChange(project, chain.items, chain.selectedIndex)
            LOG.debug("Opened the Visual Git commit diff chain of ${chain.items.size} file(s) at index ${chain.selectedIndex}")
            true
        } catch (exception: ProcessCanceledException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Failed to open the Visual Git commit diff", exception)
            false
        }
    }

    private fun changeFor(project: Project, root: Path, commit: GitLogCommit, file: GitCommitFile): Change? {
        if (file.status == GitCommitFileStatus.TYPE_CHANGED) {
            return null
        }
        val parent = commit.parents.firstOrNull()
        val before = if (file.status == GitCommitFileStatus.ADDED || parent == null) {
            null
        } else {
            val path = VcsUtil.getFilePath(root.resolve(file.originalPath ?: file.path), false)
            GitContentRevision.createRevision(path, GitRevisionNumber(parent), project)
        }
        val after = if (file.status == GitCommitFileStatus.DELETED) {
            null
        } else {
            GitContentRevision.createRevision(VcsUtil.getFilePath(root.resolve(file.path), false), GitRevisionNumber(commit.hash), project)
        }
        return if (before == null && after == null) null else Change(before, after)
    }

    private val LOG = logger<GitViewCommitDiffOpener>()
}