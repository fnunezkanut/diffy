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
import com.github.fnunezkanut.bbcloud.git.view.BranchMergeState
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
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
 * Modal that confirms deleting a local branch. [mergeState] decides the Force delete checkbox: greyed out for a merged
 * branch, and required (OK stays disabled until it is ticked) for an unmerged one. [remoteBranch] is the tracking branch
 * that "Delete remote branch" removes; without one the checkbox is disabled.
 */
internal class GitViewDeleteBranchDialog(
    project: Project,
    private val branchName: String,
    private val remoteBranch: RemoteBranchTarget?,
    private val mergeState: BranchMergeState
) : DialogWrapper(project) {
    private val force = mutableStateOf(false)
    private val deleteRemote = mutableStateOf(false)

    init {
        title = DiffyBundle.message("gitView.branch.delete.dialog.title")
        init()
        isOKActionEnabled = deleteConfirmEnabled(mergeState = mergeState, force = false)
    }

    /** The choices to run, or null when the user cancelled. */
    fun showAndGetChoice(): BranchDeletionChoice? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Delete Branch dialog in the Visual Git")
            return null
        }
        val choice = BranchDeletionChoice(
            force = effectiveForce(mergeState = mergeState, force = force.value),
            deleteRemote = deleteRemote.value && remoteBranch != null
        )
        LOG.info(
            "User confirmed the Delete Branch dialog in the Visual Git: force=${choice.force}, deleteRemote=${choice.deleteRemote}, mergeState=$mergeState"
        )
        return choice
    }

    override fun doOKAction() {
        if (!deleteConfirmEnabled(mergeState = mergeState, force = force.value)) {
            return
        }
        super.doOKAction()
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            DeleteBranchContent(
                branchName = branchName,
                remoteBranch = remoteBranch,
                mergeState = mergeState,
                force = force.value,
                deleteRemote = deleteRemote.value,
                onForceChange = { value ->
                    force.value = value
                    isOKActionEnabled = deleteConfirmEnabled(mergeState = mergeState, force = value)
                },
                onDeleteRemoteChange = { value -> deleteRemote.value = value }
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    companion object {
        private val LOG = logger<GitViewDeleteBranchDialog>()
        private const val PREFERRED_WIDTH = 460
        private const val PREFERRED_HEIGHT = 180
    }
}

@Composable
private fun DeleteBranchContent(
    branchName: String,
    remoteBranch: RemoteBranchTarget?,
    mergeState: BranchMergeState,
    force: Boolean,
    deleteRemote: Boolean,
    onForceChange: (Boolean) -> Unit,
    onDeleteRemoteChange: (Boolean) -> Unit
) {
    val forceEnabled = forceDeleteEnabled(mergeState = mergeState)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(space = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            key = AllIconsKeys.General.Warning,
            contentDescription = DiffyBundle.message("gitView.branch.delete.dialog.warning"),
            modifier = Modifier.size(size = 32.dp)
        )
        Column(modifier = Modifier.weight(weight = 1f), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.branch.delete.dialog.heading"), fontWeight = FontWeight.Bold)
            Text(text = DiffyBundle.message("gitView.branch.delete.dialog.prompt"))
            Text(text = branchName, maxLines = 2, overflow = TextOverflow.Ellipsis)
            CheckboxRow(
                text = DiffyBundle.message("gitView.branch.delete.dialog.force"),
                checked = force && forceEnabled,
                onCheckedChange = onForceChange,
                enabled = forceEnabled
            )
            if (mergeState == BranchMergeState.UNMERGED) {
                Text(text = DiffyBundle.message("gitView.branch.delete.dialog.unmerged"), color = contextHelpForeground())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(space = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CheckboxRow(
                    text = DiffyBundle.message("gitView.branch.delete.dialog.remote"),
                    checked = deleteRemote && remoteBranch != null,
                    onCheckedChange = onDeleteRemoteChange,
                    enabled = remoteBranch != null
                )
                if (remoteBranch != null) {
                    Text(
                        text = DiffyBundle.message("gitView.branch.delete.dialog.remoteTarget", remoteBranch.label),
                        color = contextHelpForeground()
                    )
                }
            }
        }
    }
}