package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.TaskChange

/** Sends a task change from a comment thread card to Bitbucket; [onResult] runs on the EDT with true when Bitbucket accepted it. */
fun interface CommentTaskEditor {
    fun applyTaskChange(change: TaskChange, onResult: (Boolean) -> Unit)
}