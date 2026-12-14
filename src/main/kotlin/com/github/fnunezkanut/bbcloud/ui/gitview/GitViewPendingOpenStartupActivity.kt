package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** Opens `visual.git` in a work tree window that was opened by Diffy and marked in [DiffyGitViewPendingOpens]. */
class GitViewPendingOpenStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        val basePath = project.basePath ?: return
        if (!DiffyGitViewPendingOpens.getInstance().consume(projectBasePath = Path.of(basePath))) {
            return
        }
        LOG.debug("Opening the pending Visual Git tab for a work tree project")
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) {
                DiffyGitViewEditorOpener.getInstance(project = project).open(requestFocus = true)
            }
        }
    }

    companion object {
        private val LOG = logger<GitViewPendingOpenStartupActivity>()
    }
}