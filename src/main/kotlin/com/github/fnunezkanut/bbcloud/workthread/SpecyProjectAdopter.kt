package com.github.fnunezkanut.bbcloud.workthread

import kotlinx.datetime.TimeZone
import java.nio.file.Path
import kotlin.time.Instant

/**
 * Creates the record of a project's new Specy plan when the user sends its first prompt. It runs no git command and
 * writes no file: the plan is named after the local time of the prompt ([SpecyPlanName.initialBase]), with `-2`, `-3`
 * … when a plan file of that name already exists, and the Plan turn writes the plan file.
 */
class SpecyProjectAdopter(
    private val now: () -> Instant,
    private val timeZone: () -> TimeZone,
    private val planFileExists: (Path) -> Boolean,
    private val register: (WorkThreadRecord) -> Unit
) {
    /** Registers and returns the new record of [plan]. */
    fun start(plan: SpecyModeDecision.NewPlan): WorkThreadRecord {
        val startedAt = now()
        val base = SpecyPlanName.initialBase(now = startedAt, timeZone = timeZone())
        val name = SpecyPlanName.freeBase(base = base) { candidate ->
            planFileExists(WorkThreadPlanFile.path(projectRoot = plan.projectRoot, workThreadName = candidate))
        }
        val projectName = plan.projectName.ifBlank { plan.projectRoot.fileName?.toString().orEmpty() }.ifBlank { name }
        val root = plan.projectRoot.toAbsolutePath().normalize()
        val record = WorkThreadRecord(
            name = name,
            branchName = plan.branch ?: projectName,
            worktreePath = root,
            sourceCheckoutRoot = root,
            repoSlug = projectName,
            workspace = null,
            createdAt = startedAt,
            startPoint = null,
            fetchFailed = false
        )
        register(record)
        return record
    }
}