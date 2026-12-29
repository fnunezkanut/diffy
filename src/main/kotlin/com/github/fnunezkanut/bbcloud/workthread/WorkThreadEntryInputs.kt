package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.GitHeadBranchReader
import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Reads the [WorkThreadEntryInput] of a project. Call it off the EDT. */
internal object WorkThreadEntryInputs {
    suspend fun read(project: Project): WorkThreadEntryInput {
        val basePath = project.basePath?.let { text -> Path.of(text) }
            ?: return WorkThreadEntryInput(projectBasePath = null, projectName = project.name, record = null, currentBranch = null)
        return WorkThreadEntryInput(
            projectBasePath = basePath,
            projectName = project.name,
            record = WorkThreadRegistry.getInstance().find(worktreePath = basePath),
            currentBranch = GitHeadBranchReader.readBranch(projectPath = basePath)
        )
    }
}