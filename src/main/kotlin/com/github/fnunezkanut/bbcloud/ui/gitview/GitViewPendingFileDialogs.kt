package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages

/**
 * Confirmation dialogs for destructive pending-file actions in Visual Git. Both methods are EDT-only and return true
 * only for an explicit confirmation; Cancel is the default option.
 */
internal object GitViewPendingFileDialogs {
    fun confirmDiscard(project: Project, paths: List<String>, skippedNewFiles: Int): Boolean {
        val message = confirmationMessage(
            paths = paths,
            extraCount = skippedNewFiles,
            oneMessageKey = "gitView.files.discard.confirm.message.one",
            manyMessageKey = "gitView.files.discard.confirm.message.many",
            extraMessageKey = "gitView.files.discard.confirm.skipped",
            message = ::bundleMessage
        )
        val confirmed = showConfirmation(
            project = project,
            message = message,
            title = DiffyBundle.message("gitView.files.discard.confirm.title"),
            okLabel = DiffyBundle.message("gitView.files.discard.confirm.ok")
        )
        LOG.info("User ${if (confirmed) "confirmed" else "cancelled"} discarding changes in the Visual Git: count=${paths.size}")
        return confirmed
    }

    fun confirmRemove(project: Project, paths: List<String>, keptFiles: Int): Boolean {
        val message = confirmationMessage(
            paths = paths,
            extraCount = keptFiles,
            oneMessageKey = "gitView.files.remove.confirm.message.one",
            manyMessageKey = "gitView.files.remove.confirm.message.many",
            extraMessageKey = "gitView.files.remove.confirm.kept",
            message = ::bundleMessage
        )
        val confirmed = showConfirmation(
            project = project,
            message = message,
            title = DiffyBundle.message("gitView.files.remove.confirm.title"),
            okLabel = DiffyBundle.message("gitView.files.remove.confirm.ok")
        )
        LOG.info("User ${if (confirmed) "confirmed" else "cancelled"} deleting new files in the Visual Git: count=${paths.size}")
        return confirmed
    }

    fun confirmDiscardHunk(project: Project, path: String, title: String): Boolean {
        val message = DiffyBundle.message("gitView.hunks.discard.confirm.message", title, path)
        val confirmed = showConfirmation(
            project = project,
            message = message,
            title = DiffyBundle.message("gitView.hunks.discard.confirm.title"),
            okLabel = DiffyBundle.message("gitView.hunks.discard.confirm.ok")
        )
        LOG.info("User ${if (confirmed) "confirmed" else "cancelled"} discarding a hunk in the Visual Git")
        return confirmed
    }

    private fun showConfirmation(project: Project, message: String, title: String, okLabel: String): Boolean {
        val options = arrayOf(okLabel, DiffyBundle.message("gitView.files.confirm.cancel"))
        val chosen = Messages.showDialog(
            project,
            message,
            title,
            options,
            // defaultOptionIndex =
            1,
            Messages.getWarningIcon()
        )
        return chosen == 0
    }

    private fun bundleMessage(key: String, arguments: Array<out Any>): String {
        return DiffyBundle.message(key = key, *arguments)
    }

    private val LOG = logger<GitViewPendingFileDialogs>()
}

/**
 * Builds one confirmation body without the platform [Messages] API. [message] resolves a bundle key with its
 * MessageFormat arguments. Paths are capped at 10 entries so a large selection cannot overflow the dialog.
 */
internal fun confirmationMessage(
    paths: List<String>,
    extraCount: Int,
    oneMessageKey: String,
    manyMessageKey: String,
    extraMessageKey: String,
    message: (key: String, arguments: Array<out Any>) -> String
): String {
    val body = if (paths.size == 1) {
        message(oneMessageKey, arrayOf(paths.single()))
    } else {
        val listedPaths = paths.take(MAX_LISTED_PATHS).joinToString(separator = "\n") { path -> "- $path" }
        val pathList = if (paths.size > MAX_LISTED_PATHS) {
            listedPaths + "\n" + message("gitView.files.confirm.more", arrayOf(paths.size - MAX_LISTED_PATHS))
        } else {
            listedPaths
        }
        message(manyMessageKey, arrayOf<Any>(paths.size, pathList))
    }
    if (extraCount <= 0) {
        return body
    }
    return body + "\n" + message(extraMessageKey, arrayOf(extraCount))
}

private const val MAX_LISTED_PATHS = 10