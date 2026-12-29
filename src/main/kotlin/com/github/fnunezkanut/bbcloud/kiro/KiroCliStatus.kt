package com.github.fnunezkanut.bbcloud.kiro

/** The result of checking the configured `kiro-cli`. */
sealed interface KiroCliStatus {
    /** No path is stored and none was detected. */
    data object NotSet : KiroCliStatus

    /** A check is running. */
    data object Checking : KiroCliStatus

    /** The executable at [path] printed [version]. */
    data class Found(val path: String, val version: String) : KiroCliStatus

    /** Nothing executable exists at [path]. */
    data class NotExecutable(val path: String) : KiroCliStatus

    /** The executable at [path] exited with [exitCode] (null when it did not run), timed out or printed no version. */
    data class Failed(val path: String, val exitCode: Int?) : KiroCliStatus
}