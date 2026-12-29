package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path
import kotlin.time.Instant

/**
 * A Specy plan of one project: its [name] (the plan file is `.agents/plans/<name>.plan.md`, see [SpecyPlanName], unless
 * [planFileName] names another Markdown file of that folder; then [name] only titles the kiro-cli sessions), the
 * project root it belongs to ([worktreePath]), and the kiro-cli session and choices of its last turn. [createdAt] is
 * when the first prompt was sent. [branchName], [sourceCheckoutRoot], [repoSlug], [workspace], [startPoint] and
 * [fetchFailed] are kept so rows stay valid; Specy does not read them.
 */
data class WorkThreadRecord(
    val name: String,
    val branchName: String,
    val worktreePath: Path,
    val sourceCheckoutRoot: Path,
    val repoSlug: String,
    val workspace: String?,
    val createdAt: Instant,
    val startPoint: String?,
    val fetchFailed: Boolean,
    val kiroSessionId: String? = null,
    val kiroModelId: String? = null,
    val kiroEffort: String? = null,
    val kiroMemoryReflection: Boolean? = null,
    // Set when the user continued a plan file that does not have a Specy name; null for `<name>.plan.md`.
    val planFileName: String? = null
) {
    /** True when the plan was renamed with its slug, that is once the user clicked Build Plan. */
    val isImplementing: Boolean
        get() = planFileName == null && SpecyPlanName.hasSlug(name = name)

    /** True for a record in the current Specy naming or of a continued plan file; older records are ignored. */
    val isCurrent: Boolean
        get() = planFileName != null || SpecyPlanName.isCurrent(name = name)
}