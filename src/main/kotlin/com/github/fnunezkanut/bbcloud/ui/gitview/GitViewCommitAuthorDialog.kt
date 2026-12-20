@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthorSettings
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.RadioButtonRow
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

private enum class CommitAuthorMode {
    INHERITED,
    REPOSITORY
}

/**
 * Diffy-owned Commit Author modal. It offers the global git identity or a name and email stored in this repository's
 * config. Returns a [CommitAuthorRequest] on Save, or null when cancelled or when the config could not be read.
 */
internal class GitViewCommitAuthorDialog(project: Project, private val loadSettings: suspend () -> GitViewResult<GitCommitAuthorSettings>) :
    DialogWrapper(project) {
    private val mode = mutableStateOf(CommitAuthorMode.INHERITED)
    private val name = TextFieldState()
    private val email = TextFieldState()
    private val settings = mutableStateOf<GitViewResult<GitCommitAuthorSettings>?>(null)

    init {
        title = DiffyBundle.message("gitView.commit.author.dialog.title")
        setOKButtonText(DiffyBundle.message("gitView.commit.author.dialog.save"))
        init()
        isOKActionEnabled = false
    }

    /** The confirmed choice, or null when the user cancelled or the config could not be read. */
    fun showAndGetRequest(): CommitAuthorRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the commit author dialog in the Visual Git")
            return null
        }
        if (settings.value !is GitViewResult.Success) {
            LOG.debug("Commit author dialog closed without a readable git config")
            return null
        }
        val request = when (mode.value) {
            CommitAuthorMode.INHERITED -> {
                CommitAuthorRequest.UseInherited
            }
            CommitAuthorMode.REPOSITORY -> {
                CommitAuthorRequest.Override(
                    name = name.text.toString().trim(),
                    email = email.text.toString().trim()
                )
            }
        }
        LOG.info(
            "User confirmed the commit author dialog in the Visual Git: " +
                "override=${request is CommitAuthorRequest.Override}"
        )
        return request
    }

    override fun doOKAction() {
        if (settings.value !is GitViewResult.Success || currentProblem() != null) {
            return
        }
        super.doOKAction()
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            CommitAuthorContent(
                settings = settings,
                mode = mode,
                name = name,
                email = email,
                loadSettings = loadSettings,
                onSettingsLoaded = ::onSettingsLoaded,
                onChanged = ::updateOkAction
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    private fun onSettingsLoaded(result: GitViewResult<GitCommitAuthorSettings>) {
        settings.value = result
        if (result is GitViewResult.Success) {
            val loaded = result.value
            mode.value = if (loaded.hasRepositoryOverride) CommitAuthorMode.REPOSITORY else CommitAuthorMode.INHERITED
            name.setTextAndPlaceCursorAtEnd(loaded.repositoryName ?: loaded.inheritedName)
            email.setTextAndPlaceCursorAtEnd(loaded.repositoryEmail ?: loaded.inheritedEmail)
        }
        updateOkAction()
    }

    private fun currentProblem(): CommitAuthorProblem? {
        if (mode.value != CommitAuthorMode.REPOSITORY) {
            return null
        }
        return commitAuthorProblem(name = name.text.toString(), email = email.text.toString())
    }

    private fun updateOkAction() {
        isOKActionEnabled = settings.value is GitViewResult.Success && currentProblem() == null
    }

    companion object {
        private val LOG = logger<GitViewCommitAuthorDialog>()
        private const val PREFERRED_WIDTH = 520
        private const val PREFERRED_HEIGHT = 280
    }
}

@Composable
private fun CommitAuthorContent(
    settings: MutableState<GitViewResult<GitCommitAuthorSettings>?>,
    mode: MutableState<CommitAuthorMode>,
    name: TextFieldState,
    email: TextFieldState,
    loadSettings: suspend () -> GitViewResult<GitCommitAuthorSettings>,
    onSettingsLoaded: (GitViewResult<GitCommitAuthorSettings>) -> Unit,
    onChanged: () -> Unit
) {
    LaunchedEffect(Unit) {
        onSettingsLoaded(loadSettings())
    }
    LaunchedEffect(name, email) {
        snapshotFlow { name.text.toString() to email.text.toString() }.collect { onChanged() }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(space = 10.dp)
    ) {
        when (val loaded = settings.value) {
            null -> {
                LoadingRow()
            }
            is GitViewResult.Failure -> {
                LoadFailedText(message = loaded.message)
            }
            is GitViewResult.Success -> {
                LoadedContent(
                    loaded = loaded.value,
                    mode = mode,
                    name = name,
                    email = email,
                    onChanged = onChanged
                )
            }
        }
    }
}

@Composable
private fun LoadingRow() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        CircularProgressIndicator()
        Text(text = DiffyBundle.message("gitView.commit.author.dialog.loading"))
    }
}

@Composable
private fun LoadFailedText(message: String) {
    Text(
        text = DiffyBundle.message("gitView.commit.author.dialog.loadFailed", message),
        color = gitViewWarningColor()
    )
}

@Composable
private fun LoadedContent(
    loaded: GitCommitAuthorSettings,
    mode: MutableState<CommitAuthorMode>,
    name: TextFieldState,
    email: TextFieldState,
    onChanged: () -> Unit
) {
    val currentMode = mode.value
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(currentMode) {
        if (currentMode == CommitAuthorMode.REPOSITORY) {
            focusRequester.requestFocus()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(space = 10.dp)) {
        RadioButtonRow(
            text = DiffyBundle.message("gitView.commit.author.dialog.inherited"),
            selected = currentMode == CommitAuthorMode.INHERITED,
            onClick = {
                mode.value = CommitAuthorMode.INHERITED
                onChanged()
            }
        )
        InheritedIdentity(
            name = loaded.inheritedName,
            email = loaded.inheritedEmail,
            modifier = Modifier.padding(start = 28.dp)
        )
        RadioButtonRow(
            text = DiffyBundle.message("gitView.commit.author.dialog.repository"),
            selected = currentMode == CommitAuthorMode.REPOSITORY,
            onClick = {
                mode.value = CommitAuthorMode.REPOSITORY
                onChanged()
            }
        )
        IdentityField(
            label = DiffyBundle.message("gitView.commit.author.dialog.name"),
            field = name,
            enabled = currentMode == CommitAuthorMode.REPOSITORY,
            focusRequester = focusRequester,
            modifier = Modifier.padding(start = 28.dp)
        )
        IdentityField(
            label = DiffyBundle.message("gitView.commit.author.dialog.email"),
            field = email,
            enabled = currentMode == CommitAuthorMode.REPOSITORY,
            focusRequester = null,
            modifier = Modifier.padding(start = 28.dp)
        )
        if (currentMode == CommitAuthorMode.REPOSITORY) {
            val problem = commitAuthorProblem(name = name.text.toString(), email = email.text.toString())
            if (problem != null) {
                Text(
                    text = DiffyBundle.message(problem.bundleKey()),
                    color = gitViewWarningColor(),
                    modifier = Modifier.padding(start = 28.dp)
                )
            }
        }
        Text(
            text = DiffyBundle.message("gitView.commit.author.dialog.note"),
            color = contextHelpForeground()
        )
    }
}

@Composable
private fun InheritedIdentity(name: String, email: String, modifier: Modifier = Modifier) {
    val text = if (name.isBlank() || email.isBlank()) {
        DiffyBundle.message("gitView.commit.author.dialog.inheritedMissing")
    } else {
        "$name <$email>"
    }
    Text(text = text, color = contextHelpForeground(), modifier = modifier)
}

@Composable
private fun IdentityField(label: String, field: TextFieldState, enabled: Boolean, focusRequester: FocusRequester?, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Text(text = label, modifier = Modifier.width(width = 64.dp))
        TextField(
            state = field,
            enabled = enabled,
            modifier = Modifier
                .weight(weight = 1f)
                .then(if (focusRequester == null) Modifier else Modifier.focusRequester(focusRequester))
        )
    }
}

private fun CommitAuthorProblem.bundleKey(): String {
    return when (this) {
        CommitAuthorProblem.NAME_BLANK -> "gitView.commit.author.dialog.error.nameBlank"
        CommitAuthorProblem.EMAIL_BLANK -> "gitView.commit.author.dialog.error.emailBlank"
        CommitAuthorProblem.EMAIL_INVALID -> "gitView.commit.author.dialog.error.emailInvalid"
        CommitAuthorProblem.LINE_BREAK -> "gitView.commit.author.dialog.error.lineBreak"
    }
}