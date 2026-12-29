package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path
import kotlin.time.Instant

/**
 * A Markdown file in `.agents/plans/` that Specy lists under "Continue existing sessions". [recordName] is the name a
 * record of this plan gets (its kiro-cli sessions are titled `<recordName>.plan…`); [planFileName] is null for Specy
 * names, where the file is `<recordName>.plan.md`, and the file name otherwise. [time] orders the list, newest first:
 * the date in the file name when it has one, else the file's last-modified time.
 */
data class SpecyPlanEntry(val path: Path, val fileName: String, val recordName: String, val planFileName: String?, val time: Instant)