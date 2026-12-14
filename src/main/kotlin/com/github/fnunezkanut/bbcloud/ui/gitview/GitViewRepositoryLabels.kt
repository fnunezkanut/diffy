package com.github.fnunezkanut.bbcloud.ui.gitview

import java.nio.file.Path

/**
 * Builds the labels of the repository dropdown of Visual Git. The repository at the project base path shows its
 * display name; a repository under the base path shows its relative path (for example `libs/core`); any other
 * repository shows its display name followed by its absolute path. Without a base path every repository shows its
 * display name. Labels that are still equal get the absolute path
 * appended so every entry is distinguishable.
 */
object GitViewRepositoryLabels {
    fun labels(projectBasePath: Path?, repositories: List<GitViewRepository>): Map<Path, String> {
        val normalizedBase = projectBasePath?.toAbsolutePath()?.normalize()
        val initial = repositories.associate { repository ->
            repository.root to initialLabel(normalizedBase = normalizedBase, repository = repository)
        }
        val duplicates = initial.values.groupingBy { label -> label }.eachCount().filterValues { count -> count > 1 }.keys
        return initial.mapValues { (root, label) ->
            if (label in duplicates) {
                "$label ($root)"
            } else {
                label
            }
        }
    }

    private fun initialLabel(normalizedBase: Path?, repository: GitViewRepository): String {
        val root = repository.root
        if (normalizedBase == null) {
            return repository.displayName
        }
        if (root == normalizedBase) {
            return repository.displayName
        }
        if (root.startsWith(normalizedBase)) {
            return normalizedBase.relativize(root).joinToString(separator = "/") { part -> part.toString() }
        }
        return "${repository.displayName} ($root)"
    }
}