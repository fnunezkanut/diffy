package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.CurrentContentRevision
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffAction
import com.intellij.vcsUtil.VcsUtil
import java.nio.file.Path

/**
 * Opens the IntelliJ diff (HEAD against the working tree) of a pending file as a chain of every pending file, so the
 * previous and next buttons of the diff walk the list.
 */
internal object GitViewChangeDiffOpener {
    /**
     * Opens the diff of [selectedPath]. Must be called on the EDT. Returns false when the IDE has no change for the file,
     * so the caller can open the file in an editor instead.
     */
    fun open(project: Project, root: Path, entries: List<GitStatusEntry>, selectedPath: String): Boolean {
        val chain = pendingDiffChain(
            entries = entries,
            selectedPath = selectedPath,
            itemFor = { entry -> changeFor(project = project, root = root, entry = entry) }
        )
        if (chain == null) {
            LOG.info("Cannot open the Visual Git diff: the selected file has no change in the IDE change list")
            return false
        }
        return try {
            ShowDiffAction.showDiffForChange(project, chain.items, chain.selectedIndex)
            LOG.debug("Opened the Visual Git diff chain of ${chain.items.size} file(s) at index ${chain.selectedIndex}")
            true
        } catch (exception: ProcessCanceledException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Failed to open the Visual Git diff", exception)
            false
        }
    }

    private fun changeFor(project: Project, root: Path, entry: GitStatusEntry): Change? {
        val filePath = VcsUtil.getFilePath(root.resolve(entry.path), false)
        if (entry.isUntracked && !entry.isSubmodule) {
            return Change(null, CurrentContentRevision(filePath))
        }
        return ChangeListManager.getInstance(project).getChange(filePath)
    }

    private val LOG = logger<GitViewChangeDiffOpener>()
}