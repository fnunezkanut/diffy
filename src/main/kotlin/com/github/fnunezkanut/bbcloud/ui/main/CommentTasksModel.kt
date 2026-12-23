package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestTask
import com.github.fnunezkanut.bbcloud.bitbucket.TaskChange
import com.github.fnunezkanut.bbcloud.bitbucket.TaskEdits
import com.intellij.openapi.diagnostic.logger

/**
 * The tasks a comment thread card shows under its comments, and the task change in flight.
 *
 * Only one change runs at a time, because the hosts that send the changes reject a second one while the first is
 * running. A resolve or reopen is shown at once and kept until a task list confirms it or Bitbucket rejects it. The
 * state is Compose snapshot state, so the cards recompose when it changes. All access is on the EDT.
 */
class CommentTasksModel(private val editor: CommentTaskEditor, private val logContext: () -> String) {
    private var tasks: List<PullRequestTask> by mutableStateOf(emptyList())
    private val pendingResolved = mutableStateMapOf<Long, Boolean>()
    private var inFlight: Boolean by mutableStateOf(false)

    /** True while a task change is in flight; a second change is refused meanwhile. */
    val isBusy: Boolean
        get() = inFlight

    /** Shows a freshly loaded task list; null, a failed load, keeps the tasks shown now. */
    fun show(tasks: List<PullRequestTask>?) {
        if (tasks == null) {
            LOG.debug("Keeping the shown tasks of ${logContext()}; the task list could not be loaded")
            return
        }
        this.tasks = tasks
        val byId = tasks.associateBy { task -> task.id }
        val confirmed = pendingResolved.filter { (taskId, resolved) ->
            val task = byId[taskId]
            task == null || task.isResolved == resolved
        }.keys
        confirmed.forEach { taskId -> pendingResolved.remove(taskId) }
    }

    /** Forgets the tasks and any change state, for example when another pull request is shown. */
    fun reset() {
        tasks = emptyList()
        pendingResolved.clear()
        inFlight = false
    }

    /** The tasks shown under [commentId], sorted by id. */
    fun tasksFor(commentId: Long): List<PullRequestTask> {
        return tasks.filter { task -> task.commentId == commentId }.sortedBy { task -> task.id }
    }

    /** The ids of every task shown now. */
    fun taskIds(): Set<Long> {
        return tasks.map { task -> task.id }.toSet()
    }

    fun taskById(taskId: Long): PullRequestTask? {
        return tasks.firstOrNull { task -> task.id == taskId }
    }

    /** The resolved state to draw, including a resolve or reopen Bitbucket has not confirmed yet. */
    fun isResolvedShown(task: PullRequestTask): Boolean {
        return pendingResolved[task.id] ?: task.isResolved
    }

    /** Adds a task under [commentId]; blank text or a change in flight reports false without a request. */
    fun create(commentId: Long, content: String, onResult: (Boolean) -> Unit) {
        val trimmed = content.trim()
        if (trimmed.isEmpty() || inFlight) {
            LOG.debug("Not adding a task to comment $commentId in ${logContext()}: blank=${trimmed.isEmpty()}, busy=$inFlight")
            onResult(false)
            return
        }
        LOG.info("User added a task to comment $commentId in ${logContext()}")
        send(change = TaskChange.Create(content = trimmed, commentId = commentId), onResult = onResult)
    }

    /** Resolves or reopens [task]; the new state shows at once and rolls back when Bitbucket rejects it. */
    fun setResolved(task: PullRequestTask, resolved: Boolean) {
        if (inFlight) {
            LOG.debug("Ignoring a task resolution click on task ${task.id} in ${logContext()}; a task change is in progress")
            return
        }
        LOG.info("User ${if (resolved) "resolved" else "reopened"} task ${task.id} on comment ${task.commentId} in ${logContext()}")
        pendingResolved[task.id] = resolved
        send(change = TaskChange.SetResolved(taskIds = listOf(task.id), resolved = resolved)) { accepted ->
            if (!accepted) {
                pendingResolved.remove(task.id)
            }
        }
    }

    /** Replaces the text of an unresolved [task]; unchanged text reports true without a request. */
    fun edit(task: PullRequestTask, content: String, onResult: (Boolean) -> Unit) {
        val trimmed = content.trim()
        if (trimmed.isEmpty() || inFlight || isResolvedShown(task)) {
            LOG.debug("Not editing task ${task.id} in ${logContext()}: blank=${trimmed.isEmpty()}, busy=$inFlight")
            onResult(false)
            return
        }
        if (trimmed == task.content.trim()) {
            LOG.debug("Task ${task.id} in ${logContext()} is unchanged; nothing to save")
            onResult(true)
            return
        }
        LOG.info("User edited task ${task.id} in ${logContext()}")
        val edits = TaskEdits(contentUpdates = mapOf(task.id to trimmed), deletedIds = emptySet())
        send(change = TaskChange.Edit(edits), onResult = onResult)
    }

    /** Deletes [task] without asking; ignored while another change is in flight. */
    fun delete(task: PullRequestTask) {
        if (inFlight) {
            LOG.debug("Ignoring a task delete click on task ${task.id} in ${logContext()}; a task change is in progress")
            return
        }
        LOG.info("User deleted task ${task.id} on comment ${task.commentId} in ${logContext()}")
        val edits = TaskEdits(contentUpdates = emptyMap(), deletedIds = setOf(task.id))
        send(change = TaskChange.Edit(edits)) {}
    }

    private fun send(change: TaskChange, onResult: (Boolean) -> Unit) {
        inFlight = true
        editor.applyTaskChange(change = change) { accepted ->
            inFlight = false
            if (!accepted) {
                LOG.info("The ${change::class.simpleName} task change was rejected in ${logContext()}")
            }
            onResult(accepted)
        }
    }

    companion object {
        private val LOG = logger<CommentTasksModel>()
    }
}