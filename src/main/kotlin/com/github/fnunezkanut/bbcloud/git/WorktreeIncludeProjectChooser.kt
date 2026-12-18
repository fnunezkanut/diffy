package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.project.Project

/** Picks the [Project] whose git and VFS context runs a `.worktreeinclude` copy. */
object WorktreeIncludeProjectChooser {
    /**
     * Uses [sourceProject] when it is still usable. Otherwise borrows the first open project that is neither disposed
     * nor the default project; the source root is passed to the platform explicitly, so any project can supply the git
     * execution context. Returns null when no project can run the copy.
     */
    fun choose(sourceProject: Project?, openProjects: List<Project>): Project? {
        if (sourceProject != null && !sourceProject.isDisposed) {
            return sourceProject
        }
        return openProjects.firstOrNull { project -> !project.isDisposed && !project.isDefault }
    }
}