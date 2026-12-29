package com.github.fnunezkanut.bbcloud.workthread

/**
 * Which bundled instructions a kiro-cli turn of a work thread gets. [Plan] writes the plan into the plan file and asks
 * its clarifying questions in the same turn. [Clarify] applies the user's reply to the plan; it shares the planning
 * instructions and may edit only the plan file. [Implement] changes the project's code following the plan and ticks its
 * steps, without committing anything.
 */
enum class WorkThreadTurnKind {
    Plan,
    Clarify,
    Implement
}