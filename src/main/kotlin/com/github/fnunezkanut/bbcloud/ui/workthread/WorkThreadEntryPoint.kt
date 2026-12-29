package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.ui.specy.DiffySpecyService
import com.intellij.openapi.project.Project

/** What the Pull Requests tab's Specy button does: open the Specy panel of this window. Call it on the EDT. */
internal object WorkThreadEntryPoint {
    fun open(project: Project, source: String) {
        DiffySpecyService.getInstance(project = project).activate(source = source)
    }
}