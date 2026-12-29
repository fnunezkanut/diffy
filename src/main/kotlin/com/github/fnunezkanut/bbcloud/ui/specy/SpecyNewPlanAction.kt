package com.github.fnunezkanut.bbcloud.ui.specy

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction

/**
 * The "New Plan" button in the Specy tool window title: clears the page back to an empty plan, so "Continue existing
 * sessions" shows again. The plan shown before stays in `.agents/plans/` and in that list. Disabled while a turn runs or
 * when the page is empty already.
 */
internal class SpecyNewPlanAction :
    DumbAwareAction(
        DiffyBundle.message("specy.newPlan.text"),
        DiffyBundle.message("specy.newPlan.description"),
        AllIcons.General.Add
    ) {
    override fun getActionUpdateThread(): ActionUpdateThread {
        return ActionUpdateThread.BGT
    }

    override fun update(event: AnActionEvent) {
        val project = event.project
        event.presentation.isEnabled = project != null && !project.isDisposed && DiffySpecyService.getInstance(project = project).canStartNewPlan
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        DiffySpecyService.getInstance(project = project).startNewPlan()
    }
}