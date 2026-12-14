@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.github.fnunezkanut.bbcloud.ui.otherprojects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.ProjectRepositoryStatus
import com.github.fnunezkanut.bbcloud.ui.components.BranchChip
import com.github.fnunezkanut.bbcloud.ui.components.DiffyOutlinedActionButton
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.main.ActionButtonOutlines
import com.github.fnunezkanut.bbcloud.ui.main.MainPanelStatusSupport
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsCard
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.PathUtil
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** Log category for the top-level composables of this file; `thisLogger()` would bind to the wrong Compose receiver. */
private object PullRequestsFooterLogCategory

private val LOG = logger<PullRequestsFooterLogCategory>()

private val PROJECT_SOURCES = setOf(PullRequestListingSource.ProjectOpen, PullRequestListingSource.ProjectResolved)

private val WATCHED_SOURCES = setOf(PullRequestListingSource.WatchedOpen, PullRequestListingSource.WatchedResolved)

/** The current project folder as the footer shows it: the pill text and the full path for its tooltip. */
internal data class ProjectFolderLabel(val name: String, val fullPath: String?)

/** What the right side of the Pull Requests footer says about the current project. */
internal sealed interface CurrentProjectFooterNote {
    /** The project is not a Bitbucket repository of the workspace. */
    data class NotBitbucketProject(val folder: ProjectFolderLabel) : CurrentProjectFooterNote

    /** Another reason why the project could not be verified, as a finished message. */
    data class Message(val text: String) : CurrentProjectFooterNote
}

/**
 * The footer notes of the Pull Requests: a per-source failure note for the project, watched, and authored sources, the
 * truncated notes of the watched and authored sources, and a bottom row. On the left of that row sits an info scope
 * note, shown once a watched source has loaded, whose link opens the Watched Projects tab. On the right sits either an
 * orange warning that says why the current project is not a verified Bitbucket repository, or the Create Pull Request
 * button when it is one. Each side takes at most half of the width and wraps inside it on a narrow window. The warning
 * is hidden while the "In this project" unavailable card is shown, because that card already explains it. The whole
 * footer is skipped when there is nothing to say.
 */
@Composable
internal fun PullRequestsFooter(
    state: PullRequestsUiState,
    currentProject: CurrentProjectLookup?,
    projectFolder: ProjectFolderLabel,
    isCreatePullRequestVisible: Boolean,
    onCreatePullRequest: () -> Unit,
    onGoToWatchedProjects: () -> Unit
) {
    // The warning reappears through recomposition when state.card leaves CurrentProjectUnavailable.
    val currentProjectNote = (currentProject as? CurrentProjectLookup.Unavailable)
        ?.let { unavailable -> currentProjectFooterNoteOf(status = unavailable.status, folder = projectFolder) }
        ?.takeIf { state.card != PullRequestsCard.CurrentProjectUnavailable }
    val watchedLoaded = state.loadedSources.any { source -> source in WATCHED_SOURCES }
    val projectFailed = state.failedSources.any { source -> source in PROJECT_SOURCES }
    val watchedFailed = state.failedSources.any { source -> source in WATCHED_SOURCES }
    val authoredFailed = PullRequestListingSource.WorkspaceAuthored in state.failedSources
    val watchedTruncated = state.truncatedSources.any { source -> source in WATCHED_SOURCES }
    val authoredTruncated = PullRequestListingSource.WorkspaceAuthored in state.truncatedSources
    val hasNote = currentProjectNote != null ||
        projectFailed ||
        watchedFailed ||
        authoredFailed ||
        watchedTruncated ||
        authoredTruncated ||
        watchedLoaded ||
        isCreatePullRequestVisible
    if (!hasNote) {
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (projectFailed) {
            WarningLine(messageKey = "pullRequests.sourceFailed.project")
        }
        if (watchedFailed) {
            WarningLine(messageKey = "pullRequests.sourceFailed.watched")
        }
        if (authoredFailed) {
            WarningLine(messageKey = "pullRequests.sourceFailed.authored")
        }
        if (watchedTruncated) {
            WarningLine(messageKey = "pullRequests.watched.truncated")
        }
        if (authoredTruncated) {
            WarningLine(messageKey = "otherProjects.openedByMe.truncated")
        }
        // The warning and the Create Pull Request button are mutually exclusive: Found shows the button, Unavailable shows the note.
        if (watchedLoaded || currentProjectNote != null || isCreatePullRequestVisible) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (watchedLoaded) {
                    ScopeNote(
                        onGoToWatchedProjects = onGoToWatchedProjects,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                } else {
                    // Keeps the right side at the right edge when there is no scope note.
                    Spacer(modifier = Modifier.weight(1f, fill = false))
                }
                if (currentProjectNote != null) {
                    CurrentProjectNote(
                        note = currentProjectNote,
                        modifier = Modifier.weight(1f, fill = false).padding(start = 16.dp)
                    )
                }
                if (isCreatePullRequestVisible) {
                    DiffyOutlinedActionButton(
                        text = DiffyBundle.message("main.pullRequests.create"),
                        icon = AllIconsKeys.General.Add,
                        outlineColor = ActionButtonOutlines.green(),
                        enabled = true,
                        onClick = onCreatePullRequest
                    )
                }
            }
        }
    }
}

/**
 * The folder of the IDE project as a [ProjectFolderLabel]: its last path segment and the full path in the system's
 * separator style. Without a usable [basePath] the label falls back to [projectName] and has no path.
 */
internal fun projectFolderLabelOf(basePath: String?, projectName: String): ProjectFolderLabel {
    if (basePath.isNullOrBlank()) {
        return ProjectFolderLabel(name = projectName, fullPath = null)
    }
    val folderName = PathUtil.getFileName(basePath.trimEnd('/')).ifBlank { projectName }
    return ProjectFolderLabel(name = folderName, fullPath = FileUtil.toSystemDependentName(basePath))
}

/** The right-side footer note that says why the IDE project is not a verified Bitbucket repository, or null when none is needed. */
internal fun currentProjectFooterNoteOf(status: ProjectRepositoryStatus, folder: ProjectFolderLabel): CurrentProjectFooterNote? {
    return when (status) {
        is ProjectRepositoryStatus.Found -> {
            null
        }
        is ProjectRepositoryStatus.NotFound -> {
            // The Create Pull Request button is hidden for such a project, so the footer tells the user why features are missing.
            CurrentProjectFooterNote.NotBitbucketProject(folder = folder)
        }
        ProjectRepositoryStatus.NoLocalProjectPath -> {
            CurrentProjectFooterNote.Message(text = DiffyBundle.message("main.project.noBasePath"))
        }
        is ProjectRepositoryStatus.CheckFailed -> {
            if (status.repositoryWebUrl != null) {
                CurrentProjectFooterNote.Message(text = DiffyBundle.message("main.project.checkFailed", status.repositoryWebUrl))
            } else {
                CurrentProjectFooterNote.Message(text = DiffyBundle.message("main.project.checkFailedGeneric"))
            }
        }
    }
}

@Composable
private fun WarningLine(messageKey: String) {
    Text(
        text = DiffyBundle.message(messageKey),
        color = MainPanelStatusSupport.warningForeground()
    )
}

/**
 * The scope note: an info icon, plain text and a "Watched Projects" link that opens the Watched Projects tab. The link
 * wraps onto a new line when the available width is too small.
 */
@Composable
private fun ScopeNote(onGoToWatchedProjects: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(key = AllIconsKeys.General.Information, contentDescription = "Information")
        FlowRow(modifier = Modifier.weight(1f, fill = false)) {
            Text(text = DiffyBundle.message("otherProjects.attention.scopeNote.prefix"))
            Link(
                text = DiffyBundle.message("otherProjects.attention.scopeNote.watchedProjectsLink"),
                onClick = {
                    LOG.info("User opened the Watched Projects tab from the Pull Requests scope note")
                    onGoToWatchedProjects()
                }
            )
        }
    }
}

/** The orange warning about the current project: a warning icon, then the note, wrapping inside the width it gets. */
@Composable
private fun CurrentProjectNote(note: CurrentProjectFooterNote, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(key = AllIconsKeys.General.Warning, contentDescription = "Warning")
        FlowRow(
            modifier = Modifier.weight(1f, fill = false),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            when (note) {
                is CurrentProjectFooterNote.NotBitbucketProject -> {
                    ProjectFolderPill(folder = note.folder)
                    Text(
                        text = DiffyBundle.message("pullRequests.footer.notBitbucketProject.suffix"),
                        color = MainPanelStatusSupport.warningForeground()
                    )
                }
                is CurrentProjectFooterNote.Message -> {
                    Text(text = note.text, color = MainPanelStatusSupport.warningForeground())
                }
            }
        }
    }
}

/** The project folder name in a pill; hovering it shows the full folder path when one is known. */
@Composable
private fun ProjectFolderPill(folder: ProjectFolderLabel) {
    val fullPath = folder.fullPath
    if (fullPath == null) {
        BranchChip(text = folder.name)
    } else {
        DiffyTooltip(tooltip = { Text(text = fullPath) }) {
            BranchChip(text = folder.name)
        }
    }
}