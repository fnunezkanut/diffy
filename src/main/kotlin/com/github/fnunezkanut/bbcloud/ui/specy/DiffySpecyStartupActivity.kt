package com.github.fnunezkanut.bbcloud.ui.specy

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/** Starts [DiffySpecyService], which decides what Specy shows and makes its stripe button available. */
class DiffySpecyStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        DiffySpecyService.getInstance(project = project)
    }
}