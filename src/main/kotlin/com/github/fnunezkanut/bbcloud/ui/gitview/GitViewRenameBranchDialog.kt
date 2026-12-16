@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.isValidBranchName
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * Diffy-owned Rename Branch modal. The new name is prefilled and validated as the user types. When the branch has a
 * live, non-main upstream, the dialog also offers to rename that remote branch and warns about open pull requests that
 * use it as their source. Returns a [BranchRenameRequest] on Rename, or null when cancelled.
 */
internal class GitViewRenameBranchDialog(
    private val project: Project,
    private val ref: GitRefEntry,
    private val existingLocalNames: Set<String>,
    private val remoteBranchNames: Set<String>,
    private val remoteSource: RemoteBranchTarget?,
    private val remoteBranchesOnSource: Set<String>,
    private val caseSensitiveFileSystem: Boolean,
    private val pullRequestCheck: suspend () -> RenamePullRequestCheck
) : DialogWrapper(project) {
    private val name = TextFieldState(
        initialText = ref.shortName,
        initialSelection = TextRange(start = 0, end = ref.shortName.length)
    )
    private val check = mutableStateOf<RenamePullRequestCheck>(
        if (remoteSource == null) RenamePullRequestCheck.NotApplicable else RenamePullRequestCheck.Checking
    )
    private val renameRemote = mutableStateOf(false)
    private val renameRemoteTouched = mutableStateOf(false)
    private var centerPanel: JComponent? = null
    private var lastPreferredHeight = 0

    init {
        title = DiffyBundle.message("gitView.branch.rename.dialog.title")
        setOKButtonText(DiffyBundle.message("gitView.branch.rename.dialog.rename"))
        init()
        isOKActionEnabled = false
    }

    /** The confirmed request, or null when the user cancelled. */
    fun showAndGetRequest(): BranchRenameRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Rename Branch dialog in the Visual Git")
            return null
        }
        val trimmed = name.text.toString().trim()
        val remoteRename = remoteSource
            ?.takeIf { renameRemote.value && remoteRenameSelectable(check = check.value) }
            ?.let { source ->
                RemoteBranchRename(remote = source.remote, oldBranch = source.branch, newBranch = trimmed)
            }
        LOG.info(
            "User confirmed the Rename Branch dialog in the Visual Git: " +
                "remote=${remoteRename != null}, check=${check.value.javaClass.simpleName}, " +
                "openPullRequests=${(check.value as? RenamePullRequestCheck.Open)?.pullRequests?.size ?: 0}"
        )
        return BranchRenameRequest(
            oldName = ref.shortName,
            newName = trimmed,
            remoteRename = remoteRename,
            wasHead = ref.isHead
        )
    }

    override fun doOKAction() {
        if (currentProblem() != null) {
            return
        }
        super.doOKAction()
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            RenameBranchContent(
                ref = ref,
                name = name,
                problem = currentProblem(),
                remoteBranchNames = remoteBranchNames,
                remoteSource = remoteSource,
                remoteRename = renameRemote.value,
                check = check.value,
                onNameChange = { updateOkAction() },
                onRenameRemoteChange = { checked ->
                    renameRemote.value = checked
                    renameRemoteTouched.value = true
                    updateOkAction()
                },
                onCheckFinished = { result ->
                    check.value = result
                    if (!renameRemoteTouched.value) {
                        renameRemote.value = remoteRenameDefault(check = result)
                    }
                    updateOkAction()
                },
                pullRequestCheck = pullRequestCheck
            )
        }
        centerPanel = host
        updatePreferredSize()
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    private fun currentProblem(): BranchRenameProblem? {
        val targetRemoteBranches = remoteBranchesOnSource.takeIf { remoteSource != null && renameRemote.value }
        return branchRenameProblem(
            oldName = ref.shortName,
            newName = name.text.toString().trim(),
            existingLocalNames = existingLocalNames,
            caseSensitiveFileSystem = caseSensitiveFileSystem,
            remoteBranchesOnTarget = targetRemoteBranches
        )
    }

    private fun updateOkAction() {
        isOKActionEnabled = currentProblem() == null
        updatePreferredSize()
    }

    /** Lets the open pull request warning grow the dialog instead of clipping it. */
    private fun updatePreferredSize() {
        val extraLines = when {
            remoteSource == null -> {
                0
            }
            check.value is RenamePullRequestCheck.Open -> {
                val pullRequests = (check.value as RenamePullRequestCheck.Open).pullRequests
                val labels = minOf(pullRequests.size, 3)
                val more = if (pullRequests.size > 3) 1 else 0
                WARNING_LINES + labels + more
            }
            check.value is RenamePullRequestCheck.Checking || check.value is RenamePullRequestCheck.Unavailable -> {
                1
            }
            else -> {
                0
            }
        }
        val height = PREFERRED_HEIGHT + extraLines * EXTRA_LINE_HEIGHT
        val panel = centerPanel ?: return
        val changed = height != lastPreferredHeight
        lastPreferredHeight = height
        panel.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(height))
        panel.revalidate()
        if (changed && isShowing) {
            pack()
        }
    }

    companion object {
        private val LOG = logger<GitViewRenameBranchDialog>()
        private const val PREFERRED_WIDTH = 520
        private const val PREFERRED_HEIGHT = 240
        private const val WARNING_LINES = 5
        private const val EXTRA_LINE_HEIGHT = 22
    }
}

@Composable
private fun RenameBranchContent(
    ref: GitRefEntry,
    name: TextFieldState,
    problem: BranchRenameProblem?,
    remoteBranchNames: Set<String>,
    remoteSource: RemoteBranchTarget?,
    remoteRename: Boolean,
    check: RenamePullRequestCheck,
    onNameChange: () -> Unit,
    onRenameRemoteChange: (Boolean) -> Unit,
    onCheckFinished: (RenamePullRequestCheck) -> Unit,
    pullRequestCheck: suspend () -> RenamePullRequestCheck
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(name) {
        snapshotFlow { name.text.toString() }.collect { onNameChange() }
    }
    if (remoteSource != null) {
        LaunchedEffect(Unit) {
            onCheckFinished(pullRequestCheck())
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(space = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.branch.rename.dialog.current"))
            Text(
                text = ref.shortName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(weight = 1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.branch.rename.dialog.name"))
            TextField(
                state = name,
                modifier = Modifier.weight(weight = 1f).focusRequester(focusRequester)
            )
        }
        val problemKey = problem?.bundleKey()
        if (problemKey != null) {
            val problemText = if (problem == BranchRenameProblem.REMOTE_EXISTS) {
                DiffyBundle.message(problemKey, remoteSource?.remote.orEmpty())
            } else {
                DiffyBundle.message(problemKey)
            }
            Text(text = problemText, color = gitViewWarningColor())
        }
        if (problem == null && name.text.toString().trim() in remoteBranchNames) {
            Text(
                text = DiffyBundle.message("gitView.branch.rename.dialog.remoteExists"),
                color = contextHelpForeground()
            )
        }
        if (remoteSource != null) {
            val newRemoteName = name.text.toString().trim()
                .takeIf { candidate -> candidate.isNotEmpty() && isValidBranchName(name = candidate) }
                ?: remoteSource.branch
            CheckboxRow(
                text = DiffyBundle.message(
                    "gitView.branch.rename.dialog.renameRemote",
                    remoteSource.label,
                    "${remoteSource.remote}/$newRemoteName"
                ),
                checked = remoteRename,
                onCheckedChange = onRenameRemoteChange,
                enabled = remoteRenameSelectable(check = check)
            )
            when (check) {
                RenamePullRequestCheck.Checking -> {
                    Text(
                        text = DiffyBundle.message("gitView.branch.rename.dialog.prChecking"),
                        color = contextHelpForeground()
                    )
                }
                is RenamePullRequestCheck.Open -> {
                    val labels = renamePullRequestWarningLabels(pullRequests = check.pullRequests)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(space = 8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            key = AllIconsKeys.General.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(size = 16.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
                            Text(
                                text = DiffyBundle.message(
                                    "gitView.branch.rename.dialog.prWarning",
                                    check.pullRequests.size,
                                    remoteSource.label
                                ),
                                color = gitViewWarningColor()
                            )
                            labels.forEach { label ->
                                Text(text = label, color = gitViewWarningColor())
                            }
                            if (check.pullRequests.size > labels.size) {
                                Text(
                                    text = DiffyBundle.message(
                                        "gitView.branch.rename.dialog.prMore",
                                        check.pullRequests.size - labels.size
                                    ),
                                    color = gitViewWarningColor()
                                )
                            }
                        }
                    }
                }
                RenamePullRequestCheck.Unavailable -> {
                    Text(
                        text = DiffyBundle.message("gitView.branch.rename.dialog.prUnavailable"),
                        color = contextHelpForeground()
                    )
                }
                RenamePullRequestCheck.NoneOpen, RenamePullRequestCheck.NotApplicable -> {}
            }
        }
    }
}

private fun BranchRenameProblem.bundleKey(): String? {
    return when (this) {
        BranchRenameProblem.BLANK -> "gitView.branch.rename.dialog.error.blank"
        BranchRenameProblem.UNCHANGED -> null
        BranchRenameProblem.INVALID -> "gitView.branch.rename.dialog.error.invalid"
        BranchRenameProblem.MAIN_BRANCH_NAME -> "gitView.branch.rename.dialog.error.mainBranch"
        BranchRenameProblem.ALREADY_EXISTS -> "gitView.branch.rename.dialog.error.exists"
        BranchRenameProblem.REMOTE_EXISTS -> "gitView.branch.rename.dialog.error.remoteExists"
    }
}