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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.BranchWorktreeNameProblem
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverFolder
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import java.awt.Dimension
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import javax.swing.Action
import javax.swing.JComponent

/** What the user confirmed in [GitViewAttachWorktreeDialog]. */
internal data class AttachWorktreeDialogResult(
    /** The confirmed work tree name. */
    val name: String,
    /** What to do with a leftover file or folder; [LeftoverAction.NONE] when no removal was needed. */
    val leftoverAction: LeftoverAction
)

/**
 * Diffy-owned Attach to Work Tree modal. It asks for the work tree name, validates it against
 * [BranchWorktreeLayout], and shows a consent checkbox when a file or folder that is not empty is in the way. The
 * dialog returns an [AttachWorktreeDialogResult] on Attach, or null when cancelled.
 */
internal class GitViewAttachWorktreeDialog(
    project: Project,
    private val branchName: String,
    private val repoSlug: String,
    private val workTreeDirectory: Path,
    private val registeredWorktreePaths: List<Path>,
    private val freeCurrentCheckout: FreeCheckoutTarget?,
    initialName: String,
    private val trashAvailableFor: (Path) -> Boolean,
    private val userHome: Path?
) : DialogWrapper(project) {
    private val initialSuggestion = initialName
    private val name = mutableStateOf(TextFieldValue(text = initialName, selection = TextRange(start = 0, end = initialName.length)))
    private val consent = mutableStateOf(false)
    private var result: AttachWorktreeDialogResult? = null

    init {
        title = DiffyBundle.message("gitView.worktree.attach.dialog.title")
        setOKButtonText(DiffyBundle.message("gitView.worktree.attach.dialog.attach"))
        init()
        updateOkAction()
    }

    /** The confirmed name and removal action, or null when the user cancelled. */
    fun showAndGetResult(): AttachWorktreeDialogResult? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Attach to Work Tree dialog in the Visual Git")
            return null
        }
        val confirmed = result ?: return null
        LOG.info(
            "User confirmed the Attach to Work Tree dialog in the Visual Git: " +
                "nameChanged=${confirmed.name != initialSuggestion}, leftoverAction=${confirmed.leftoverAction}"
        )
        return confirmed
    }

    override fun doOKAction() {
        val evaluation = evaluate()
        if (!evaluation.canConfirm(consented = consent.value)) {
            return
        }
        val action = if (evaluation.needsConsent) evaluation.action else LeftoverAction.NONE
        if (action == LeftoverAction.DELETE_PERMANENTLY && !confirmPermanentDeletion(evaluation = evaluation)) {
            LOG.info("User declined the permanent deletion confirmation of Attach to Work Tree")
            return
        }
        result = AttachWorktreeDialogResult(name = evaluation.name, leftoverAction = action)
        super.doOKAction()
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            val evaluation = evaluate()
            AttachWorktreeContent(
                branchName = branchName,
                name = name.value,
                displayPath = displayPath(path = evaluation.target),
                evaluation = evaluation,
                consented = consent.value,
                freeCurrentCheckout = freeCurrentCheckout,
                onNameChange = { value ->
                    if (value.text != name.value.text) {
                        consent.value = false
                    }
                    name.value = value
                    updateOkAction()
                },
                onConsentChange = { checked ->
                    consent.value = checked
                    updateOkAction()
                }
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    private fun evaluate(): AttachEvaluation {
        val trimmed = name.value.text.trim()
        val problem = BranchWorktreeLayout.nameProblem(
            name = trimmed,
            repoSlug = repoSlug,
            workTreeDirectory = workTreeDirectory,
            registeredWorktreePaths = registeredWorktreePaths,
            folderState = { path -> BranchWorktreeLayout.leftoverFolder(path = path) },
            isRepositoryFolder = { path -> Files.isDirectory(path.resolve(".git"), LinkOption.NOFOLLOW_LINKS) }
        )
        val target = BranchWorktreeLayout.worktreePath(workTreeDirectory = workTreeDirectory, repoSlug = repoSlug, name = trimmed)
        val folder = if (problem == null) BranchWorktreeLayout.leftoverFolder(path = target) else LeftoverFolder.ABSENT
        val action = BranchWorktreeLayout.leftoverActionFor(
            folder = folder,
            trashAvailable = folder == LeftoverFolder.NOT_EMPTY && trashAvailableFor(target)
        )
        return AttachEvaluation(name = trimmed, target = target, problem = problem, folder = folder, action = action)
    }

    private fun updateOkAction() {
        isOKActionEnabled = evaluate().canConfirm(consented = consent.value)
    }

    private fun confirmPermanentDeletion(evaluation: AttachEvaluation): Boolean {
        return MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("gitView.worktree.attach.delete.confirm.title"),
            message = DiffyBundle.message("gitView.worktree.attach.delete.confirm.message", displayPath(path = evaluation.target))
        )
            .yesText(DiffyBundle.message("gitView.worktree.attach.delete.confirm.yes"))
            .noText(Messages.getCancelButton())
            .asWarning()
            .ask(contentPane)
    }

    private fun displayPath(path: Path): String {
        val home = userHome ?: return path.toString()
        if (path.startsWith(home)) {
            return "~/" + home.relativize(path).toString()
        }
        return path.toString()
    }

    companion object {
        private val LOG = logger<GitViewAttachWorktreeDialog>()
        private const val PREFERRED_WIDTH = 600
        private const val PREFERRED_HEIGHT = 280
    }
}

/** The validation state of the dialog for the current name. */
private data class AttachEvaluation(
    val name: String,
    val target: Path,
    val problem: BranchWorktreeNameProblem?,
    val folder: LeftoverFolder,
    val action: LeftoverAction
) {
    /** True when a file or folder that is not empty is in the way and the user must tick the consent checkbox. */
    val needsConsent: Boolean
        get() = problem == null && folder == LeftoverFolder.NOT_EMPTY

    fun canConfirm(consented: Boolean): Boolean {
        return problem == null && (!needsConsent || consented)
    }
}

@Composable
private fun AttachWorktreeContent(
    branchName: String,
    name: TextFieldValue,
    displayPath: String,
    evaluation: AttachEvaluation,
    consented: Boolean,
    freeCurrentCheckout: FreeCheckoutTarget?,
    onNameChange: (TextFieldValue) -> Unit,
    onConsentChange: (Boolean) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        Text(text = boldBranchDescription(branchName = branchName))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.worktree.attach.dialog.name"))
            TextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.weight(weight = 1f).focusRequester(focusRequester)
            )
        }
        Text(
            text = DiffyBundle.message("gitView.worktree.attach.dialog.path", displayPath),
            color = contextHelpForeground(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        when (freeCurrentCheckout) {
            is FreeCheckoutTarget.Branch -> {
                Text(
                    text = DiffyBundle.message("gitView.worktree.attach.dialog.switchWarning", freeCurrentCheckout.name),
                    color = gitViewWarningColor()
                )
            }
            FreeCheckoutTarget.Detach -> {
                Text(
                    text = DiffyBundle.message("gitView.worktree.attach.dialog.detachWarning"),
                    color = gitViewWarningColor()
                )
            }
            null -> {}
        }
        LeftoverSection(evaluation = evaluation, consented = consented, onConsentChange = onConsentChange)
        val problem = evaluation.problem
        if (problem != null) {
            Text(text = problemMessage(problem = problem), color = gitViewWarningColor())
        }
    }
}

@Composable
private fun LeftoverSection(evaluation: AttachEvaluation, consented: Boolean, onConsentChange: (Boolean) -> Unit) {
    if (evaluation.problem != null) {
        return
    }
    when (evaluation.folder) {
        LeftoverFolder.EMPTY_DIRECTORY -> {
            Text(text = DiffyBundle.message("gitView.worktree.attach.dialog.leftoverEmpty"), color = contextHelpForeground())
        }
        LeftoverFolder.NOT_EMPTY -> {
            val checkboxKey = if (evaluation.action == LeftoverAction.MOVE_TO_TRASH) {
                "gitView.worktree.attach.dialog.trashCheckbox"
            } else {
                "gitView.worktree.attach.dialog.deleteCheckbox"
            }
            CheckboxRow(text = DiffyBundle.message(checkboxKey), checked = consented, onCheckedChange = onConsentChange)
            if (evaluation.action == LeftoverAction.DELETE_PERMANENTLY) {
                Text(
                    text = DiffyBundle.message("gitView.worktree.attach.dialog.deleteWarning"),
                    color = JewelTheme.globalColors.text.error
                )
            }
        }
        LeftoverFolder.ABSENT,
        LeftoverFolder.SYMBOLIC_LINK -> {}
    }
}

private const val BRANCH_PLACEHOLDER = "\u0000"

/** The dialog description with [branchName] in bold. */
private fun boldBranchDescription(branchName: String): AnnotatedString {
    val template = DiffyBundle.message("gitView.worktree.attach.dialog.description", BRANCH_PLACEHOLDER)
    val parts = template.split(BRANCH_PLACEHOLDER)
    return buildAnnotatedString {
        parts.forEachIndexed { index, part ->
            if (index > 0) {
                withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) { append(branchName) }
            }
            append(part)
        }
    }
}

private fun problemMessage(problem: BranchWorktreeNameProblem): String {
    return when (problem) {
        BranchWorktreeNameProblem.EMPTY -> {
            DiffyBundle.message("gitView.worktree.attach.problem.empty")
        }
        BranchWorktreeNameProblem.INVALID_CHARACTERS -> {
            DiffyBundle.message("gitView.worktree.attach.problem.invalid")
        }
        BranchWorktreeNameProblem.TOO_LONG -> {
            DiffyBundle.message("gitView.worktree.attach.problem.tooLong", BranchWorktreeLayout.MAX_NAME_LENGTH)
        }
        BranchWorktreeNameProblem.RESERVED_PULL_REQUEST_NAME -> {
            DiffyBundle.message("gitView.worktree.attach.problem.reserved")
        }
        BranchWorktreeNameProblem.ALREADY_EXISTS -> {
            DiffyBundle.message("gitView.worktree.attach.problem.exists")
        }
        BranchWorktreeNameProblem.FOLDER_IS_REPOSITORY -> {
            DiffyBundle.message("gitView.worktree.attach.problem.repository")
        }
        BranchWorktreeNameProblem.FOLDER_IS_SYMBOLIC_LINK -> {
            DiffyBundle.message("gitView.worktree.attach.problem.symbolicLink")
        }
    }
}