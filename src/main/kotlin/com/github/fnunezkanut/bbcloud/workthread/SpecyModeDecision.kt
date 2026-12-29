package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * What the Specy panel shows in a project window. Every kind of project (normal, pull request work tree, branch work
 * tree or any other) gets the same Plan page; only a window without a project root has nothing to plan on.
 */
sealed interface SpecyModeDecision {
    /** The default project, or a project without a base path. */
    data object NoProject : SpecyModeDecision

    /** The project's current plan. */
    data class WorkThread(val record: WorkThreadRecord) : SpecyModeDecision

    /**
     * A project without a current plan: the Plan page with an empty prompt. [projectName] and [branch] (null without git
     * or with a detached `HEAD`) fill the record the first prompt creates.
     */
    data class NewPlan(val projectRoot: Path, val projectName: String, val branch: String?) : SpecyModeDecision

    companion object {
        /** A current-format record of the project gives [WorkThread]; no record, or an older Specy record, gives [NewPlan]. */
        fun decide(input: WorkThreadEntryInput): SpecyModeDecision {
            val basePath = input.projectBasePath ?: return NoProject
            val record = input.record
            if (record != null && record.isCurrent) {
                return WorkThread(record = record)
            }
            return NewPlan(projectRoot = basePath, projectName = input.projectName, branch = input.currentBranch)
        }
    }
}