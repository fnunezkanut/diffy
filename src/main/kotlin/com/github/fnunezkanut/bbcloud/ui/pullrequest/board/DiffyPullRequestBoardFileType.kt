package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.intellij.openapi.fileTypes.FileType
import javax.swing.Icon

/**
 * The file type of the in-memory `kanban.pr` board tab. It has a distinct default extension but no file name
 * association; the platform routes [DiffyPullRequestBoardVirtualFile] to its editor through this type.
 */
object DiffyPullRequestBoardFileType : FileType {
    override fun getName(): String {
        return "Bitbucket Cloud PR Kanban"
    }

    override fun getDescription(): String {
        return DiffyBundle.message("fileType.pullRequestBoard.description")
    }

    override fun getDefaultExtension(): String {
        return "prkanban"
    }

    override fun getIcon(): Icon {
        return DiffyPluginIcons.prKanbanIcon
    }

    override fun isBinary(): Boolean {
        return false
    }

    override fun isReadOnly(): Boolean {
        return true
    }
}