@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * Modal that asks before applying a stash. "Delete after applying" is unticked every time the dialog opens. While a
 * rebase, merge, cherry-pick or revert is in progress ([operationState]) a warning line is shown; OK stays enabled.
 */
internal class GitViewApplyStashDialog(project: Project, private val stashMessage: String, private val operationState: GitOperationState) :
    DialogWrapper(project) {
    private val deleteAfterApplying = mutableStateOf(false)

    init {
        title = DiffyBundle.message("gitView.stash.apply.dialog.title")
        init()
    }

    /** The choices to run, or null when the user cancelled. */
    fun showAndGetChoice(): StashApplyChoice? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Apply Stash dialog in the Visual Git")
            return null
        }
        val choice = StashApplyChoice(deleteAfterApplying = deleteAfterApplying.value)
        LOG.info(
            "User confirmed the Apply Stash dialog in the Visual Git: deleteAfterApplying=${choice.deleteAfterApplying}, operationState=$operationState"
        )
        return choice
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            ApplyStashContent(
                stashMessage = stashMessage,
                operationState = operationState,
                deleteAfterApplying = deleteAfterApplying.value,
                onDeleteAfterApplyingChange = { value -> deleteAfterApplying.value = value }
            )
        }
        val height = if (stashOperationWarningKey(state = operationState) == null) PREFERRED_HEIGHT else PREFERRED_HEIGHT_WITH_WARNING
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(height))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    companion object {
        private val LOG = logger<GitViewApplyStashDialog>()
        private const val PREFERRED_WIDTH = 440
        private const val PREFERRED_HEIGHT = 140
        private const val PREFERRED_HEIGHT_WITH_WARNING = 190
    }
}

@Composable
private fun ApplyStashContent(
    stashMessage: String,
    operationState: GitOperationState,
    deleteAfterApplying: Boolean,
    onDeleteAfterApplyingChange: (Boolean) -> Unit
) {
    val warningKey = stashOperationWarningKey(state = operationState)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(space = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            key = AllIconsKeys.General.Information,
            contentDescription = DiffyBundle.message("gitView.stash.apply.dialog.information"),
            modifier = Modifier.size(size = 32.dp)
        )
        Column(modifier = Modifier.weight(weight = 1f), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.stash.apply.dialog.heading"), fontWeight = FontWeight.Bold)
            Text(text = DiffyBundle.message("gitView.stash.apply.dialog.prompt", stashMessage), maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (warningKey != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(space = 6.dp), verticalAlignment = Alignment.Top) {
                    Icon(key = AllIconsKeys.General.Warning, contentDescription = null)
                    Text(text = DiffyBundle.message(warningKey), color = gitViewWarningColor())
                }
            }
            CheckboxRow(
                text = DiffyBundle.message("gitView.stash.apply.dialog.delete"),
                checked = deleteAfterApplying,
                onCheckedChange = onDeleteAfterApplyingChange
            )
        }
    }
}