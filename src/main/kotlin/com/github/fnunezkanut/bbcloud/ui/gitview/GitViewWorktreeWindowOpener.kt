package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.project.LocalRepositoryProjectOpener
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Opens or focuses a work tree window together with its `visual.git` tab.
 *
 * New windows are marked before opening so [GitViewPendingOpenStartupActivity] can open the tab after startup. An
 * already-open window is focused by [LocalRepositoryProjectOpener.openOrFocus], then its existing or new tab is opened
 * directly.
 */
internal object GitViewWorktreeWindowOpener {
    private val LOG = logger<GitViewWorktreeWindowOpener>()

    /**
     * Opens [worktreePath] under [displayName] and its `visual.git` tab.
     *
     * Returns false when the IDE could not open the project. [focusProject] is invoked after the open/focus call and is
     * responsible for bringing the resulting window to the front.
     */
    suspend fun open(displayName: String, worktreePath: Path, focusProject: (Project) -> Unit): Boolean {
        val pendingOpens = DiffyGitViewPendingOpens.getInstance()
        pendingOpens.add(worktreePath = worktreePath)
        val opened = LocalRepositoryProjectOpener.openOrFocus(
            repoSlug = displayName,
            checkoutPath = worktreePath
        )
        if (opened == null) {
            pendingOpens.consume(projectBasePath = worktreePath)
            LOG.debug("Could not open the work tree project for Visual Git")
            return false
        }
        if (opened.wasAlreadyOpen) {
            pendingOpens.consume(projectBasePath = worktreePath)
            withContext(Dispatchers.EDT) {
                if (!opened.project.isDisposed) {
                    DiffyGitViewEditorOpener.getInstance(project = opened.project).open(requestFocus = true)
                }
            }
        }
        focusProject(opened.project)
        return true
    }
}