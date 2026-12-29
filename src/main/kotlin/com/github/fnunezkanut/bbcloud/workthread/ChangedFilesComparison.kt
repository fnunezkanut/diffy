package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.util.io.FileUtil
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Finds the files a Plan run changed besides the plan file, from two snapshots of the project's changed and
 * unversioned files. Each snapshot maps a path to a fingerprint of its change, so a file that was already changed
 * before the run but changed again shows up too.
 */
object ChangedFilesComparison {
    /** The paths changed during the run, other than [planFile], relative to [projectRoot] when inside it, sorted. */
    fun changedOutsidePlan(before: Map<String, String>, after: Map<String, String>, planFile: Path, projectRoot: Path): List<String> {
        val plan = planFile.toAbsolutePath().normalize().toString()
        return after
            .filter { (path, fingerprint) -> before[path] != fingerprint }
            .keys
            .filterNot { path -> FileUtil.pathsEqual(normalized(path = path), plan) }
            .map { path -> relativeTo(path = path, projectRoot = projectRoot) }
            .sorted()
    }

    private fun relativeTo(path: String, projectRoot: Path): String {
        val absolute = normalized(path = path) ?: return path
        val root = projectRoot.toAbsolutePath().normalize()
        val file = Path.of(absolute)
        return if (file.startsWith(root)) root.relativize(file).toString() else absolute
    }

    private fun normalized(path: String): String? {
        return try {
            Path.of(path).toAbsolutePath().normalize().toString()
        } catch (_: InvalidPathException) {
            null
        }
    }
}