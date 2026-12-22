package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import java.nio.file.Path

/**
 * Describes one comment input: the collapsed placeholder, how the expanded editor is labelled, what text it starts with,
 * and what submitting it does. The same Markdown editor serves the top level comment, a reply and an edit, so those differ
 * only in this description. [submit] is callback shaped so that a single bridging implementation can hop onto the event
 * dispatch thread and await the result.
 */
class CommentInput(
    /** Names the input in the log, for example "comment", "reply" or "comment edit". */
    val label: String,
    val placeholder: String,
    val submitLabel: String,
    /** Already formatted with the submit shortcut. */
    val submitHint: String,
    /** Shown under the editor when the submission is rejected, while the draft is kept. */
    val failureMessage: String,
    /** The Markdown the editor starts with; empty for a new comment or reply. */
    val initialText: String = "",
    val submit: (content: String, onResult: (Boolean) -> Unit) -> Unit,
    /**
     * Uploads an image file to the repository Downloads for embedding in the draft. Null hides the Upload image button;
     * implementations call back on the event dispatch thread.
     */
    val uploadImage: ((file: Path, onResult: (CommentImageUploadResult) -> Unit) -> Unit)? = null
) {
    companion object {
        /**
         * The input for a task composer target. Task targets use the one-line task field rather than the Markdown
         * editor, so this input is never shown; submitting it is rejected.
         */
        fun unusedTaskInput(): CommentInput {
            return CommentInput(
                label = "task",
                placeholder = "",
                submitLabel = "",
                submitHint = "",
                failureMessage = "",
                submit = { _, onResult -> onResult(false) }
            )
        }
    }
}