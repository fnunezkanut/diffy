package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages

/**
 * Modal prompts of the Attach to Work Tree flow in Visual Git. Every method is EDT-only and only returns the user's
 * choice; git execution and state changes stay in the view model.
 */
internal object GitViewAttachWorktreeMessages {
    private val LOG = logger<GitViewAttachWorktreeMessages>()

    /**
     * Asks whether to open [worktree], which already holds [branchName], instead of creating a work tree. [others] are
     * further work trees that hold the branch. Returns true only for the Open Work Tree choice.
     */
    fun confirmOpenExisting(project: Project, branchName: String, worktree: WorktreeLocation, others: List<WorktreeLocation>): Boolean {
        val lines = (listOf(worktree) + others).joinToString(separator = "\n") { location ->
            "- ${worktreeTooltipLine(location = location)}"
        }
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.worktree.attach.existing.title"),
            message = DiffyBundle.message(
                "gitView.worktree.attach.existing.message",
                branchName,
                worktreeDisplayName(location = worktree),
                lines
            )
        )
            .yesText(DiffyBundle.message("gitView.worktree.attach.existing.open"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        LOG.info("User ${if (confirmed) "chose to open" else "cancelled opening"} the work tree that holds the branch")
        return confirmed
    }

    /** Tells the user that [branchName] has uncommitted work in this window, so it cannot be moved away. */
    fun showDirty(project: Project, branchName: String) {
        Messages.showWarningDialog(
            project,
            DiffyBundle.message("gitView.worktree.attach.dirty.message", branchName),
            DiffyBundle.message("gitView.worktree.attach.dirty.title")
        )
        LOG.info("User dismissed the uncommitted-work warning of Attach to Work Tree")
    }

    /**
     * Asks whether the work trees holding [branchName] may be removed. The branch and its commits stay. Changes are
     * stashed under [stashMessage], locked work trees are unlocked, and this window closes when it is one of the
     * removed work trees.
     */
    fun confirmDetach(project: Project, branchName: String, worktrees: List<WorktreeLocation>, closesThisWindow: Boolean, stashMessage: String): Boolean {
        val lines = worktrees.joinToString(separator = "\n") { location ->
            "- ${worktreeTooltipLine(location = location)}"
        }
        val message = buildString {
            append(DiffyBundle.message("gitView.worktree.detach.dialog.message", branchName, lines, stashMessage))
            if (worktrees.any { worktree -> worktree.isGitLocked }) {
                append("\n\n")
                append(DiffyBundle.message("gitView.worktree.detach.dialog.locked"))
            }
            if (closesThisWindow) {
                append("\n\n")
                append(DiffyBundle.message("gitView.worktree.detach.dialog.messageCurrentWindow"))
            }
        }
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.worktree.detach.dialog.title"),
            message = message
        )
            .yesText(DiffyBundle.message("gitView.worktree.detach.dialog.confirm"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        LOG.info("User ${if (confirmed) "confirmed" else "cancelled"} detaching a branch from its work tree")
        return confirmed
    }

    /** Explains that no projects directory is configured. Returns true when the user chose Open Settings. */
    fun showProjectsDirectoryMissing(project: Project): Boolean {
        val openSettings = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.worktree.attach.noProjectsDirectory.title"),
            message = DiffyBundle.message("gitView.worktree.attach.noProjectsDirectory.message")
        )
            .yesText(DiffyBundle.message("gitView.worktree.attach.noProjectsDirectory.openSettings"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        LOG.info("Attach to Work Tree found no projects directory: openSettings=$openSettings")
        return openSettings
    }

    /**
     * Asks whether the leftover folder of [worktreeName] may be deleted permanently, because it could not be moved to
     * the Trash. Returns true only for the Delete Permanently choice.
     */
    fun confirmPermanentDeleteAfterTrashFailure(project: Project, worktreeName: String): Boolean {
        val message = DiffyBundle.message("gitView.worktree.attach.delete.confirm.trashFailed") + "\n" +
            DiffyBundle.message("gitView.worktree.attach.delete.confirm.message", worktreeName)
        val confirmed = MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.worktree.attach.delete.confirm.title"),
            message = message
        )
            .yesText(DiffyBundle.message("gitView.worktree.attach.delete.confirm.yes"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(project)
        LOG.info("User ${if (confirmed) "confirmed" else "declined"} permanent deletion after the Trash failed")
        return confirmed
    }
}