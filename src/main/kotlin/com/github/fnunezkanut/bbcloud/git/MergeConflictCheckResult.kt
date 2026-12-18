package com.github.fnunezkanut.bbcloud.git

/** Whether merging two commits would conflict, as `git merge-tree --write-tree` reports it. */
enum class MergeConflictCheckResult {
    /** The merge applies without conflicts. */
    Clean,

    /** The merge has at least one conflict. */
    Conflicts,

    /** The check could not run: an old git without `--write-tree`, a missing commit, a timeout or another error. */
    Unknown
}

/** Maps the exit code of `git merge-tree --write-tree`: 0 is clean, 1 has conflicts, anything else is unknown. */
internal fun mergeConflictCheckResultOf(exitCode: Int?): MergeConflictCheckResult {
    return when (exitCode) {
        0 -> MergeConflictCheckResult.Clean
        1 -> MergeConflictCheckResult.Conflicts
        else -> MergeConflictCheckResult.Unknown
    }
}