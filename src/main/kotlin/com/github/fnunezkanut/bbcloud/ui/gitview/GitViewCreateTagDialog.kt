@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * Diffy-owned Create Tag modal. The target is the immutable commit captured by the commit-row or local-branch menu.
 * The dialog returns a [TagCreationRequest] on Create Tag, or null when cancelled.
 */
internal class GitViewCreateTagDialog(
    private val project: Project,
    private val target: GitTagTarget,
    private val existingTagNames: Set<String>,
    private val remote: String?,
    private val pushInProgress: Boolean
) : DialogWrapper(project) {
    private val name = mutableStateOf(TextFieldValue(text = ""))
    private val pushAllTags = mutableStateOf(false)

    init {
        title = DiffyBundle.message("gitView.tag.dialog.title")
        setOKButtonText(DiffyBundle.message("gitView.tag.dialog.create"))
        init()
        isOKActionEnabled = false
    }

    /** The confirmed request, or null when the user cancelled. */
    fun showAndGetRequest(): TagCreationRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Create Tag dialog in the Visual Git")
            return null
        }
        val push = pushAllTags.value && remote != null && !pushInProgress
        val request = TagCreationRequest(
            name = name.value.text.trim(),
            target = target,
            remote = remote.takeIf { push },
            pushAllTags = push
        )
        LOG.info(
            "User confirmed the Create Tag dialog in the Visual Git: targetKind=${target.kind}, " +
                "targetHash=${target.commitHash}, pushAllTags=$push, remote=${request.remote}"
        )
        return request
    }

    override fun doOKAction() {
        if (currentProblem() != null) {
            return
        }
        super.doOKAction()
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            CreateTagContent(
                target = target,
                name = name.value,
                problem = currentProblem(),
                pushAllTags = pushAllTags.value,
                remote = remote,
                pushInProgress = pushInProgress,
                onNameChange = {
                    name.value = it
                    updateOkAction()
                },
                onPushAllTagsChange = { pushAllTags.value = it }
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    private fun currentProblem(): TagNameProblem? {
        return tagNameProblem(name = name.value.text.trim(), existingTagNames = existingTagNames)
    }

    private fun updateOkAction() {
        isOKActionEnabled = currentProblem() == null
    }

    companion object {
        private val LOG = logger<GitViewCreateTagDialog>()
        private const val PREFERRED_WIDTH = 540
        private const val PREFERRED_HEIGHT = 220
    }
}

@Composable
private fun CreateTagContent(
    target: GitTagTarget,
    name: TextFieldValue,
    problem: TagNameProblem?,
    pushAllTags: Boolean,
    remote: String?,
    pushInProgress: Boolean,
    onNameChange: (TextFieldValue) -> Unit,
    onPushAllTagsChange: (Boolean) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(space = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.tag.dialog.name"))
            TextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.weight(weight = 1f).focusRequester(focusRequester)
            )
        }
        if (problem != null) {
            Text(text = DiffyBundle.message(problem.bundleKey()), color = gitViewWarningColor())
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            val labelKey = when (target.kind) {
                GitTagTargetKind.COMMIT -> "gitView.tag.dialog.target"
                GitTagTargetKind.LOCAL_BRANCH -> "gitView.tag.dialog.branchTarget"
            }
            Text(text = DiffyBundle.message(labelKey))
            Text(
                text = tagTargetPreview(target = target),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(weight = 1f)
            )
        }
        DiffyTooltip(tooltip = { Text(text = pushAllTagsTooltip(remote = remote, pushInProgress = pushInProgress)) }) {
            CheckboxRow(
                text = DiffyBundle.message("gitView.tag.dialog.pushAllTags"),
                checked = pushAllTags,
                onCheckedChange = onPushAllTagsChange,
                enabled = remote != null && !pushInProgress
            )
        }
    }
}

private fun pushAllTagsTooltip(remote: String?, pushInProgress: Boolean): String {
    return when {
        remote == null -> DiffyBundle.message("gitView.tag.dialog.pushAllTags.noRemote")
        pushInProgress -> DiffyBundle.message("gitView.tag.dialog.pushAllTags.pushInProgress")
        else -> DiffyBundle.message("gitView.tag.dialog.pushAllTags.tooltip", remote)
    }
}

private fun tagTargetPreview(target: GitTagTarget): String {
    val identity = when (target.kind) {
        GitTagTargetKind.COMMIT -> target.shortHash
        GitTagTargetKind.LOCAL_BRANCH -> "${target.label} (${target.shortHash})"
    }
    return listOfNotNull(identity, target.subject?.takeIf { subject -> subject.isNotBlank() }).joinToString(separator = " ")
}

private fun TagNameProblem.bundleKey(): String {
    return when (this) {
        TagNameProblem.BLANK -> "gitView.tag.dialog.error.blank"
        TagNameProblem.INVALID -> "gitView.tag.dialog.error.invalid"
        TagNameProblem.ALREADY_EXISTS -> "gitView.tag.dialog.error.exists"
    }
}