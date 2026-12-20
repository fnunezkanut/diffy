package com.github.fnunezkanut.bbcloud.ui.gitview

import java.nio.file.Path

/**
 * Decides which repositories found on disk Visual Git adds to the IDE version control, so the repository dropdown
 * lists every git project of a folder that holds several clones, such as a Multi-Project Workspace.
 */
object GitViewRepositoryRegistration {
    /**
     * Returns the roots of [discovered] to add, in their order. When the project folder [basePath] is itself a
     * repository, only that root is considered: clones in the subfolders of a repository are usually ignored local
     * checkouts, not projects. Roots are left out when they are already version control roots ([mappedRoots]), when the
     * user mapped them to `<None>` ([noneMappedRoots]), when Visual Git added them before ([previouslyAdded]; a
     * missing one means the user removed its mapping), or when the whole project is mapped to `<None>`
     * ([projectMappedToNone]), because the user turned version control off.
     */
    fun rootsToAdd(
        basePath: Path,
        discovered: List<Path>,
        mappedRoots: Set<Path>,
        noneMappedRoots: Set<Path>,
        previouslyAdded: Set<Path>,
        projectMappedToNone: Boolean
    ): List<Path> {
        if (projectMappedToNone) {
            return emptyList()
        }
        val base = normalized(path = basePath)
        val candidates = discovered.map { root -> normalized(path = root) }.distinct()
        val scoped = if (base in candidates) listOf(base) else candidates
        val excluded = (mappedRoots + noneMappedRoots + previouslyAdded).map { root -> normalized(path = root) }.toSet()
        return scoped.filterNot { root -> root in excluded }
    }

    private fun normalized(path: Path): Path {
        return path.toAbsolutePath().normalize()
    }
}