package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The open one-line task field of a card host: the add field of a thread or the edit field of a task. The host holds
 * this object, so the typed text survives recompositions and editor inlay rebuilds. Line breaks in [initialText] and in
 * pasted text become single spaces, because the field shows one line. Use on the EDT.
 */
class TaskInputState(val target: ConversationComposerTarget, initialText: String) {
    val text: TextFieldState = TextFieldState(initialText = flatten(initialText))

    var isSubmitting: Boolean by mutableStateOf(false)
        private set

    var hasFailed: Boolean by mutableStateOf(false)
        private set

    /** Sends the text through [model]; [onAccepted] runs when Bitbucket accepted it, and a rejection keeps the text and shows the failure line. */
    fun submit(model: CommentTasksModel, onAccepted: () -> Unit) {
        val content = flatten(text.text.toString())
        if (isSubmitting || content.isBlank()) {
            return
        }
        isSubmitting = true
        hasFailed = false
        val onResult: (Boolean) -> Unit = { accepted ->
            isSubmitting = false
            if (accepted) {
                onAccepted()
            } else {
                hasFailed = true
            }
        }
        when (target.kind) {
            ConversationComposerKind.EditTask -> {
                val task = target.taskId?.let { taskId -> model.taskById(taskId) }
                if (task == null) {
                    onResult(false)
                } else {
                    model.edit(task = task, content = content, onResult = onResult)
                }
            }
            else -> {
                model.create(commentId = target.commentId, content = content, onResult = onResult)
            }
        }
    }

    companion object {
        private val LINE_BREAK = Regex("\\s*\\R\\s*")

        /** Joins the lines of [text] with single spaces. */
        fun flatten(text: String): String {
            return LINE_BREAK.replace(text, " ")
        }
    }
}