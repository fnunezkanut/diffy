package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.FileLineCount
import com.intellij.openapi.util.io.FileUtil
import java.nio.file.Path

/**
 * Parses the `git diff -z --no-renames` outputs [BuildChangesRecorder] reads after a build: `--name-status` for the
 * status of each path and `--numstat` for its line counts.
 */
object BuildDiffParser {
    /** `--name-status -z` prints `<status>\0<path>\0` pairs; `A` is added, `D` deleted, everything else modified. */
    fun nameStatus(output: String): Map<String, BuildFileStatus> {
        val tokens = output.split(NUL).filter { token -> token.isNotEmpty() }
        val result = LinkedHashMap<String, BuildFileStatus>()
        var index = 0
        while (index + 1 < tokens.size) {
            val code = tokens[index]
            val path = tokens[index + 1]
            result[path] = statusOf(code = code)
            index += 2
        }
        return result
    }

    /** `--numstat -z --no-renames` prints `<added>\t<removed>\t<path>\0` records; `-` counts mean a binary file. */
    fun numstat(output: String): Map<String, FileLineCount> {
        val result = LinkedHashMap<String, FileLineCount>()
        output.split(NUL).forEach { record ->
            val parsed = parseNumstatRecord(record = record)
            if (parsed != null) {
                result[parsed.first] = parsed.second
            }
        }
        return result
    }

    /**
     * Joins the two outputs into the changed files of the repository at [repositoryRoot], in git's order, without the
     * file at [excluded] (the plan file). Display paths are relative to [projectRoot] when the file is inside it, else
     * the repository folder name followed by the repository-relative path.
     */
    fun changedFiles(repositoryRoot: Path, projectRoot: Path, nameStatus: String, numstat: String, excluded: Path?): List<BuildChangedFile> {
        val statuses = nameStatus(output = nameStatus)
        val counts = numstat(output = numstat)
        val root = repositoryRoot.toAbsolutePath().normalize()
        val project = projectRoot.toAbsolutePath().normalize()
        val excludedPath = excluded?.toAbsolutePath()?.normalize()?.toString()
        return statuses.mapNotNull { (path, status) ->
            val absolute = root.resolve(path).normalize()
            if (excludedPath != null && FileUtil.pathsEqual(absolute.toString(), excludedPath)) {
                null
            } else {
                val count = counts[path] ?: FileLineCount(linesAdded = 0, linesRemoved = 0, isBinary = false)
                BuildChangedFile(
                    repositoryRoot = repositoryRoot,
                    path = path,
                    displayPath = displayPath(absolute = absolute, path = path, repositoryRoot = root, projectRoot = project),
                    status = status,
                    linesAdded = count.linesAdded,
                    linesRemoved = count.linesRemoved,
                    isBinary = count.isBinary
                )
            }
        }
    }

    private fun statusOf(code: String): BuildFileStatus {
        return when (code.first()) {
            'A' -> BuildFileStatus.Added
            'D' -> BuildFileStatus.Deleted
            else -> BuildFileStatus.Modified
        }
    }

    private fun parseNumstatRecord(record: String): Pair<String, FileLineCount>? {
        val firstTab = record.indexOf(TAB)
        val secondTab = if (firstTab < 0) -1 else record.indexOf(TAB, startIndex = firstTab + 1)
        if (secondTab < 0) {
            return null
        }
        val added = record.substring(0, firstTab)
        val removed = record.substring(firstTab + 1, secondTab)
        val path = record.substring(secondTab + 1)
        if (path.isEmpty()) {
            return null
        }
        if (added == BINARY && removed == BINARY) {
            return path to FileLineCount(linesAdded = 0, linesRemoved = 0, isBinary = true)
        }
        val addedCount = added.toIntOrNull() ?: return null
        val removedCount = removed.toIntOrNull() ?: return null
        return path to FileLineCount(linesAdded = addedCount, linesRemoved = removedCount, isBinary = false)
    }

    private fun displayPath(absolute: Path, path: String, repositoryRoot: Path, projectRoot: Path): String {
        if (absolute.startsWith(projectRoot) && absolute != projectRoot) {
            return projectRoot.relativize(absolute).toString().replace(oldChar = '\\', newChar = '/')
        }
        val folder = repositoryRoot.fileName?.toString()
        return if (folder.isNullOrEmpty()) path else "$folder/$path"
    }

    private const val NUL = "\u0000"
    private const val TAB = '\t'
    private const val BINARY = "-"
}