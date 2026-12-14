package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages

/**
 * Warning modals for local branch checkout in Visual Git. Both methods are EDT-only and only return the user's choice;
 * git execution and state changes stay in the view model.
 */
internal object GitViewBranchCheckoutDialog {
    /** Shows why [branchName] cannot be checked out in this window because other worktrees hold it. */
    fun showLocked(project: Project, branchName: String, locations: List<WorktreeLocation>) {
        val worktreeLines = locations.joinToString(separator = "\n") { location ->
            "- ${worktreeTooltipLine(location = location)}"
        }
        val title = DiffyBundle.message("gitView.branch.checkout.locked.title")
        val message = DiffyBundle.message("gitView.branch.checkout.locked.message", branchName, worktreeLines)
        Messages.showWarningDialog(project, message, title)
        LOG.info("User dismissed the Visual Git branch-locked warning: worktrees=${locations.size}")
    }

    /**
     * Asks whether to check out [targetBranch] despite uncommitted work or an unreadable working-tree status. Returns
     * true only for the explicit Switch Branch choice; Cancel, Escape and dialog close return false.
     */
    fun confirmCheckout(project: Project, targetBranch: String, warningKind: CheckoutWarningKind): Boolean {
        val (titleKey, messageKey) = when (warningKind) {
            CheckoutWarningKind.UNCOMMITTED_CHANGES -> {
                "gitView.branch.checkout.dirty.title" to "gitView.branch.checkout.dirty.message"
            }
            CheckoutWarningKind.STATUS_UNAVAILABLE -> {
                "gitView.branch.checkout.statusUnknown.title" to "gitView.branch.checkout.statusUnknown.message"
            }
        }
        val options = arrayOf(
            DiffyBundle.message("gitView.branch.checkout.dirty.confirm"),
            DiffyBundle.message("gitView.branch.checkout.dirty.cancel")
        )
        val chosen = Messages.showDialog(
            project,
            DiffyBundle.message(messageKey, targetBranch),
            DiffyBundle.message(titleKey),
            options,
            // defaultOptionIndex =
            1,
            Messages.getWarningIcon()
        )
        val confirmed = chosen == 0
        LOG.info("User ${if (confirmed) "confirmed" else "cancelled"} Visual Git branch checkout: reason=$warningKind")
        return confirmed
    }

    private val LOG = logger<GitViewBranchCheckoutDialog>()
}