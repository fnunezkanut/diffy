@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * What the Stash dialog returns on Stash. [message] is empty when the user left the optional field blank. [paths] are
 * the pathspec taken when the user clicked Stash selected.
 */
data class StashRequest(val message: String, val paths: List<String>)

/**
 * Diffy-owned Stash modal for the checked files only: an optional message, then one stash entry for [paths] through
 * `git stash push --pathspec-from-file`. The message is optional because git creates a `WIP on <branch>: ...` entry
 * without one. A typed message is recorded by git as `On <branch>: <message>`, so the branch name is part of the stash
 * message either way. Files that are not in [paths] stay in the working copy.
 */
internal class GitViewStashDialog(project: Project, private val paths: List<String>, private val fileCount: Int) : DialogWrapper(project) {
    private val message = mutableStateOf(TextFieldValue(text = ""))

    init {
        title = DiffyBundle.message("gitView.stash.dialog.title")
        setOKButtonText(DiffyBundle.message("gitView.stash.dialog.stash"))
        init()
    }

    /** The confirmed choices, or null when the user cancelled. */
    fun showAndGetRequest(): StashRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Stash dialog in the Visual Git")
            return null
        }
        val request = StashRequest(message = message.value.text.trim(), paths = paths)
        LOG.info(
            "User confirmed the Stash dialog in the Visual Git: count=$fileCount, " +
                "hasMessage=${request.message.isNotEmpty()}"
        )
        return request
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            StashContent(
                message = message.value,
                fileCount = fileCount,
                onMessageChange = { value -> message.value = value }
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    companion object {
        private val LOG = logger<GitViewStashDialog>()
        private const val PREFERRED_WIDTH = 520
        private const val PREFERRED_HEIGHT = 140
    }
}

/** The dialog description for [fileCount] selected files. */
internal fun stashDialogDescription(fileCount: Int): String {
    return if (fileCount == 1) {
        DiffyBundle.message("gitView.stash.dialog.description.one")
    } else {
        DiffyBundle.message("gitView.stash.dialog.description.many", fileCount)
    }
}

@Composable
private fun StashContent(message: TextFieldValue, fileCount: Int, onMessageChange: (TextFieldValue) -> Unit) {
    val focusRequester = androidx.compose.runtime.remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(space = 12.dp)
    ) {
        Text(text = stashDialogDescription(fileCount = fileCount))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            Text(text = DiffyBundle.message("gitView.stash.dialog.message"))
            TextField(
                value = message,
                onValueChange = onMessageChange,
                placeholder = { Text(text = DiffyBundle.message("gitView.stash.dialog.message.placeholder")) },
                modifier = Modifier.weight(weight = 1f).focusRequester(focusRequester)
            )
        }
    }
}