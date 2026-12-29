package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/** One file a Specy build (an Implement turn) added, edited or deleted. */
data class BuildChangedFile(
    // The root of the git repository the file belongs to.
    val repositoryRoot: Path,
    // The path relative to [repositoryRoot] with `/` separators, as git prints it.
    val path: String,
    // The path the row shows: relative to the project root with `/` separators.
    val displayPath: String,
    val status: BuildFileStatus,
    val linesAdded: Int,
    val linesRemoved: Int,
    val isBinary: Boolean
) {
    /** The last segment of [displayPath]. */
    val fileName: String
        get() = displayPath.substringAfterLast(delimiter = '/')

    /** The folder part of [displayPath] before the file name; empty when the file is at the top level. */
    val folder: String
        get() = displayPath.substringBeforeLast(delimiter = '/', missingDelimiterValue = "")
}