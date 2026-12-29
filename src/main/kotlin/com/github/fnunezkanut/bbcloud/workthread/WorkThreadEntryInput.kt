package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * What [SpecyModeDecision] knows about the current window: its root, its name, the plan record stored for the root (of
 * any format), and the checked-out branch (null without git or with a detached `HEAD`).
 */
data class WorkThreadEntryInput(val projectBasePath: Path?, val projectName: String, val record: WorkThreadRecord?, val currentBranch: String?)