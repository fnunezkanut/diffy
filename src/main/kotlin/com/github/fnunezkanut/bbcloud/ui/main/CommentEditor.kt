package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.CommentChange
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Comment operations of the displayed pull request; implementations call back on the event dispatch thread. */
interface CommentEditor {
    /** Null until the tool window is bound to a project. */
    fun project(): Project?

    /** [content] is Markdown; [onResult] receives true when Bitbucket accepted the comment. */
    fun addComment(content: String, onResult: (Boolean) -> Unit)

    /** [onResult] receives true when Bitbucket accepted the change. */
    fun applyCommentChange(change: CommentChange, onResult: (Boolean) -> Unit)

    /** Uploads the image [file] to the repository Downloads of the displayed pull request; [onResult] runs on the EDT. */
    fun uploadCommentImage(file: Path, onResult: (CommentImageUploadResult) -> Unit)
}