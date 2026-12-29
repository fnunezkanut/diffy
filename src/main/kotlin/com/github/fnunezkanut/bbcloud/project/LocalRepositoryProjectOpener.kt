package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** Opens or focuses a local repository checkout in the IDE. */
object LocalRepositoryProjectOpener {
    data class OpenedProject(val project: Project, val wasAlreadyOpen: Boolean)

    private val LOG = logger<LocalRepositoryProjectOpener>()

    /**
     * Focuses the IDE window of the project already open at [checkoutPath], or opens [checkoutPath] in a new window when
     * no such project is open. The caller must have verified that [checkoutPath] is a directory.
     *
     * Returns the focused or opened project result, or null when the project could not be opened. The method is suspend
     * so it must be called from a coroutine; [ProjectUtil.openOrImportAsync] runs the open off the EDT.
     *
     * The options use `forceOpenInNewFrame = true`, which always opens a new IDE frame rather than asking the platform
     * to attach to an already-open window. The `createOptionsToOpenDotIdeaOrCreateNewIfNotExists` helper from the
     * platform is `@Internal` and suspend, so it is not usable from plugin code; the `OpenProjectTask { ... }` builder
     * is used instead.
     *
     * [beforeOpen] runs for a newly opened project before it opens (through the public `withBeforeOpenCallback`); it is
     * not called when the project was already open.
     */
    suspend fun openOrFocus(repoSlug: String, checkoutPath: Path, beforeOpen: ((Project) -> Unit)? = null): OpenedProject? {
        LOG.info("Opening local repository $repoSlug at $checkoutPath")
        // Focusing a window requests app attention, which the platform asserts must run on the EDT.
        val existingProject = withContext(Dispatchers.EDT) {
            ProjectUtil.findAndFocusExistingProjectForPath(checkoutPath)
        }
        if (existingProject != null) {
            LOG.info("Focused the open project for local repository $repoSlug")
            addWorktreeToRecentProjectsGroup(checkoutPath = checkoutPath)
            return OpenedProject(
                project = existingProject,
                wasAlreadyOpen = true
            )
        }
        val options = OpenProjectTask {
            forceOpenInNewFrame = true
            if (beforeOpen != null) {
                withBeforeOpenCallback { project ->
                    beforeOpen(project)
                    true
                }
            }
        }
        val openedProject = ProjectUtil.openOrImportAsync(
            file = checkoutPath,
            options = options
        ) ?: run {
            LOG.warn("Could not open local repository $repoSlug at $checkoutPath")
            return null
        }
        addWorktreeToRecentProjectsGroup(checkoutPath = checkoutPath)
        return OpenedProject(
            project = openedProject,
            wasAlreadyOpen = false
        )
    }

    /**
     * Groups the pull request and branch worktrees in Recent Projects. Plain source clones are ignored by the
     * respective layout filters, so this is safe for every checkout this object opens.
     */
    private fun addWorktreeToRecentProjectsGroup(checkoutPath: Path) {
        val recentProjects = PullRequestWorktreeRecentProjects.getInstance()
        recentProjects.addToGroup(
            worktreePath = checkoutPath,
            groupName = DiffyBundle.message("recentProjects.group.name")
        )
        val workTreeDirectory = DiffyConfigurationService.getInstance().workTreeDirectoryOrNull()
        if (workTreeDirectory != null) {
            recentProjects.addBranchWorktreeToGroup(
                worktreePath = checkoutPath,
                workTreeDirectory = Path.of(workTreeDirectory),
                groupName = DiffyBundle.message("recentProjects.branchGroup.name")
            )
        }
    }
}