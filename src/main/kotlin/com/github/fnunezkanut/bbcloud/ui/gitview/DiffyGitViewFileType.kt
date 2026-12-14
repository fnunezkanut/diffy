package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.intellij.openapi.fileTypes.FileType
import javax.swing.Icon

/**
 * A dedicated file type for the `visual.git` tab. The platform routes a [DiffyGitViewVirtualFile] to
 * [DiffyGitViewFileEditorProvider] through this type. It is registered without file name extensions, so no `*.git`
 * file on disk is claimed.
 */
object DiffyGitViewFileType : FileType {
    override fun getName(): String = "Diffy Visual Git"

    override fun getDescription(): String = DiffyBundle.message("fileType.gitView.description")

    override fun getDefaultExtension(): String = "git"

    override fun getIcon(): Icon {
        return DiffyPluginIcons.gitViewIcon
    }

    override fun isBinary(): Boolean = false

    override fun isReadOnly(): Boolean = true
}