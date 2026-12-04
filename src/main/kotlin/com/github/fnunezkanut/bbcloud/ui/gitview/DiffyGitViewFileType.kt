package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.intellij.openapi.fileTypes.FileType
import javax.swing.Icon

/**
 * A dedicated file type for the `<project>.bitbucket` tab. The platform routes a [DiffyGitViewVirtualFile] to
 * [DiffyGitViewFileEditorProvider] through this type. It is registered without file name extensions, so real
 * `*.bitbucket` files on disk are not claimed.
 */
object DiffyGitViewFileType : FileType {
    override fun getName(): String = "Diffy Bitbucket Git View"

    override fun getDescription(): String = DiffyBundle.message("fileType.gitView.description")

    override fun getDefaultExtension(): String = "bitbucket"

    override fun getIcon(): Icon {
        return DiffyPluginIcons.gitViewIcon
    }

    override fun isBinary(): Boolean = false

    override fun isReadOnly(): Boolean = true
}