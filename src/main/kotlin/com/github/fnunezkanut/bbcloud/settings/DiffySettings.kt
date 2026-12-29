package com.github.fnunezkanut.bbcloud.settings

import com.github.fnunezkanut.bbcloud.project.WatchedProjectMapping
import com.github.fnunezkanut.bbcloud.toolwindow.DiffyToolWindowTab
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger

// State name kept as "BbCloud..." so existing user settings keep loading.
@State(name = "BbCloudSettings", storages = [Storage("bbcloud-settings.xml")])
class DiffySettings : SimplePersistentStateComponent<DiffySettings.State>(State()) {
    class State : BaseState() {
        var organizationUrl by string("")

        var workspaceSlug by string("")

        var projectsDirectory by string("")

        /**
         * The watched projects, as a single-level map keyed by repository slug whose value is the watched boolean.
         * There is no workspace layer: the map is a rebuildable cache of the repositories found under the currently
         * configured projects directory and workspace. Any change to those inputs empties the map first
         * and then rebuilds it (see [com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService.saveProjectsDirectory]
         * and [com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService.saveOAuthSetup]), so there is never a moment
         * where slugs from two different workspaces coexist. As a consequence of emptying first, a transient verify
         * failure right after a directory change leaves the map empty rather than restoring stale entries; that is
         * intentional. The local folder path and the former manual flag are not persisted.
         *
         * The persisted option is deliberately named `watchedRepos`, not `watchedProjects`. An earlier build stored
         * `watchedProjects` as a two-level `map<String, WorkspaceWatchedProjectsState>`; when the field type was
         * flattened to `map<String, Boolean>`, deserializing that legacy nested element into a boolean map faulted and
         * corrupted the load of the whole component, silently dropping `workspaceSlug` and `projectsDirectory` as well.
         * Renaming the option makes the platform ignore the stale legacy `watchedProjects` element on load instead of
         * mis-deserializing it, so the other settings survive. The map is a rebuildable cache, so starting empty and
         * repopulating on the first rescan is the intended migration (no legacy values are carried over).
         */
        var watchedRepos by map<String, Boolean>()

        /**
         * The configured avatar/icon URL of each watched repository, as a flat map keyed by repository slug. Like
         * [watchedRepos], this is a rebuildable cache tied to the currently configured projects directory and workspace:
         * it is written only on a Sync/rescan (from the repo-existence call discovery already makes),
         * read with zero API calls when the Watched Projects tab binds, and cleared whenever [watchedRepos] is cleared
         * (see [clearWatchedProjects]). Only the URL is persisted, never the image bytes; the bytes live in an
         * in-memory cache and re-download cheaply over the public CDN because they carry no access token. A repository
         * without an avatar has no entry here, which the UI renders as a neutral placeholder.
         */
        var repoAvatarUrls by map<String, String>()

        /**
         * The Exclude checkbox states and the two dropdowns of the Pull Requests tab. Each is a view preference, persisted
         * across restarts. The option names are part of the persisted XML; do not rename them without a migration (see
         * [watchedRepos] for the earlier corruption incident). The names were renamed from the former `inbox*` names, and
         * the platform ignores the stale elements on load, so filters saved under the old names reset to the defaults once.
         * `BaseState` omits values equal to the default, so fresh installs get these defaults automatically.
         *
         * Default true: hide pull requests that are not Open (Merged, Declined).
         */
        var pullRequestsExcludeResolved by property(true)

        /** Default false: when true, hide the PRs the current user has approved. */
        var pullRequestsExcludeApprovedByMe by property(false)

        /** Default true: hide draft pull requests. */
        var pullRequestsExcludeDrafts by property(true)

        /** The Created by dropdown of the Pull Requests, persisted as the [PullRequestUserScope] name. Default AssignedToMe. */
        var pullRequestsAuthorScope by string(PullRequestUserScope.AssignedToMe.name)

        /**
         * The project scope dropdown of the Pull Requests, persisted as the [PullRequestProjectScope] name. Default
         * [PullRequestProjectScope.AnyProject].
         */
        var pullRequestsProjectScope by string(PullRequestProjectScope.AnyProject.name)

        /** Default false: when true, the PR Kanban board hides the PRs the current user has approved. */
        var pullRequestBoardExcludeApprovedByMe by property(false)

        /** The user scope dropdown of the PR Kanban board, as the [PullRequestUserScope] name. Default AssignedToMe. */
        var pullRequestBoardUserScope by string(PullRequestUserScope.AssignedToMe.name)

        /** The project scope dropdown of the PR Kanban board, as the [PullRequestProjectScope] name. Default AnyProject. */
        var pullRequestBoardProjectScope by string(PullRequestProjectScope.AnyProject.name)

        /**
         * The divider position of the pull-request page split layout, as the fraction of the width given to the left
         * pane. It is a view preference shared by all pull-request tabs and survives IDE restarts. The option name is
         * part of the persisted XML; do not rename it without a migration. The value is clamped to
         * [MIN_PR_PAGE_SPLIT_FRACTION]..[MAX_PR_PAGE_SPLIT_FRACTION] on read and write, so a hand-edited value cannot
         * push the divider to an edge.
         *
         * Default [DEFAULT_PR_PAGE_SPLIT_FRACTION]: the left pane takes three quarters of the width.
         */
        var prPageSplitFraction by property(DEFAULT_PR_PAGE_SPLIT_FRACTION)

        /**
         * Default false: when true, the Watched Projects table lists only watched projects. It is a view preference,
         * so it is kept across a settings reset. The option name is part of the persisted XML; do not rename it
         * without a migration.
         */
        var watchedProjectsShowOnlyWatched by property(false)

        /**
         * Default false: when true, the Notifications tab lists only unread notifications. It is a view preference,
         * so it is kept across a settings reset. The option name is part of the persisted XML; do not rename it
         * without a migration.
         */
        var notificationsShowOnlyUnread by property(false)

        /**
         * Default false: when true, the Notifications tab hides notifications whose actor is a bot. It is a view
         * preference, so it is kept across a settings reset. The option name is part of the persisted XML; do not
         * rename it without a migration.
         */
        var notificationsFilterOutBots by property(false)

        /**
         * Default false: when true, the diffs of Markdown files in a pull request work tree open with soft-wrapped
         * lines. It is a view preference, so it is kept across a settings reset. The option name is part of the
         * persisted XML; do not rename it without a migration. `BaseState` omits the default value, so existing
         * installs need no migration.
         */
        var markdownDiffWrapLines by property(false)

        /**
         * Default true: when true, the right side of the pull request diffs of a work tree is the editable work tree
         * file, as long as the work tree is at or ahead of the pull request source commit. It is a view preference, so
         * it is kept across a settings reset. The option name is part of the persisted XML; do not rename it without a
         * migration. `BaseState` omits the default value, so existing installs need no migration.
         */
        var editableSourceSideInDiffs by property(true)

        /**
         * Default false: when true, the main branch of each watched project is fetched from Bitbucket every 5 minutes and
         * the local main branch is fast-forwarded when that is safe. It is set back to false by a settings reset. The
         * option name is part of the persisted XML; do not rename it without a migration. `BaseState` omits the default
         * value, so existing installs need no migration.
         */
        var autoUpdateMainBranches by property(false)

        /**
         * Default false: when true, a pull request work tree opened after the change is checked out on a local
         * branch named `diffy/pr<number>__<branch>` instead of the pull request source branch, so the user's own
         * local branch of that name is never checked out, moved or created. Work trees that already exist keep
         * their branch. It is set back to false by a settings reset. The option name is part of the persisted XML;
         * do not rename it without a migration. `BaseState` omits the default value, so existing installs need no
         * migration.
         */
        var separatePullRequestWorktreeBranch by property(false)

        /**
         * Default true: when true, a new pull request work tree or a new branch work tree gets the local files that
         * the source clone's `.worktreeinclude` lists, before the work tree window opens. Existing work trees are not
         * touched. It is set back to true by a settings reset. The option name is part of the persisted XML; do not
         * rename it without a migration. `BaseState` omits the default value, so existing installs need no migration.
         */
        var copyWorktreeIncludeFiles by property(true)

        /**
         * The absolute path of the `kiro-cli` executable that the Plan -> PR workflow runs. Empty means not set: the
         * Settings page and the work thread flow then try to detect it. It is cleared by a settings reset. The option
         * name is part of the persisted XML; do not rename it without a migration. `BaseState` omits the default
         * value, so existing installs need no migration.
         */
        var kiroCliPath by string("")

        /**
         * The user's own Specy instructions for Plan and Clarify turns, edited on the Settings page. Empty means the
         * instructions shipped with the plugin (`workthread/planInstructions.md`). It is cleared by a settings reset.
         * The option name is part of the persisted XML; do not rename it without a migration. `BaseState` omits the
         * default value, so existing installs need no migration.
         */
        var specyPlanInstructions by string("")

        /**
         * The user's own Specy instructions for Implement turns, edited on the Settings page. Empty means the
         * instructions shipped with the plugin (`workthread/implementInstructions.md`). It is cleared by a settings
         * reset. The option name is part of the persisted XML; do not rename it without a migration.
         */
        var specyImplementInstructions by string("")

        /**
         * Default false: when true, the Visual Git graph includes remote-tracking branches. It is an IDE-wide view
         * preference shared by all Visual Git tabs and projects, and it is set back to false by a settings reset.
         * The option name is part of the persisted XML; do not rename it without a migration.
         */
        var visualGitShowRemoteBranches by property(false)

        /**
         * Default true: when true, the Visual Git commit table shows the Commit (short hash) column. It is an IDE-wide view
         * preference shared by all Visual Git tabs and projects, and it is set back to true by a settings reset.
         * The option name is part of the persisted XML; do not rename it without a migration. `BaseState` omits the default
         * value, so existing installs need no migration.
         */
        var visualGitShowCommitHashes by property(true)

        /**
         * Default false: when true, the Visual Git history is listed in ancestor order (`git log --topo-order`) instead of
         * date order. It is an IDE-wide view preference shared by all Visual Git tabs and projects, and it is set back to
         * false by a settings reset. The option name is part of the persisted XML; do not rename it without a migration.
         * `BaseState` omits the default value, so existing installs need no migration.
         */
        var visualGitUseAncestorOrdering by property(false)

        /**
         * The widths of the Visual Git commit-table columns, in logical dp. They are IDE-wide view preferences shared
         * by every Visual Git tab, and a settings reset restores the defaults. A stored zero Description width means
         * automatic sizing: the column fills the space left by the other columns until the user resizes it.
         * `BaseState` omits the default values, so existing installs need no migration.
         */
        var visualGitGraphColumnWidthDp by property(22)
        var visualGitCommitDateColumnWidthDp by property(150)
        var visualGitCommitAuthorColumnWidthDp by property(180)
        var visualGitCommitHashColumnWidthDp by property(70)
        var visualGitCommitDescriptionColumnWidthDp by property(0)

        /**
         * Default false: set to true once the plugin has turned on "Collapse unchanged fragments" for pull request
         * diffs, so a later choice of the user is not overwritten. The option name is part of the persisted XML; do not
         * rename it without a migration.
         */
        var collapseUnchangedDefaultApplied by property(false)

        /**
         * The tool window tab that was selected last, persisted as the [DiffyToolWindowTab] name. It is a view
         * preference: the tool window opens on this tab, and a settings reset puts it back to Pull Requests. The option
         * name and the enum entry names are part of the persisted XML; do not rename them without a migration.
         */
        var lastSelectedTab by string(DiffyToolWindowTab.PullRequests.name)
    }

    /** The tool window tab that was selected last. See [State.lastSelectedTab]. Unset or unknown names fall back to Pull Requests. */
    var lastSelectedTab: DiffyToolWindowTab
        get() = parseTab(stored = state.lastSelectedTab)
        set(value) {
            state.lastSelectedTab = value.name
        }

    /** Whether the plugin already applied the collapse-unchanged default. See [State.collapseUnchangedDefaultApplied]. */
    var collapseUnchangedDefaultApplied: Boolean
        get() = state.collapseUnchangedDefaultApplied
        set(value) {
            state.collapseUnchangedDefaultApplied = value
        }

    /** Whether Markdown diffs open with soft-wrapped lines. See [State.markdownDiffWrapLines]. */
    var markdownDiffWrapLines: Boolean
        get() = state.markdownDiffWrapLines
        set(value) {
            state.markdownDiffWrapLines = value
        }

    /** Whether the source side of pull request diffs is the editable work tree file. See [State.editableSourceSideInDiffs]. */
    var editableSourceSideInDiffs: Boolean
        get() = state.editableSourceSideInDiffs
        set(value) {
            state.editableSourceSideInDiffs = value
        }

    /** Whether the main branch of each watched project is kept up to date. See [State.autoUpdateMainBranches]. */
    var autoUpdateMainBranches: Boolean
        get() = state.autoUpdateMainBranches
        set(value) {
            state.autoUpdateMainBranches = value
        }

    /** Whether a pull request work tree is checked out on its own local `diffy/pr<number>__<branch>` branch. See [State.separatePullRequestWorktreeBranch]. */
    var separatePullRequestWorktreeBranch: Boolean
        get() = state.separatePullRequestWorktreeBranch
        set(value) {
            state.separatePullRequestWorktreeBranch = value
        }

    /** Whether new work trees receive the local files matched by the source clone's `.worktreeinclude`. See [State.copyWorktreeIncludeFiles]. */
    var copyWorktreeIncludeFiles: Boolean
        get() = state.copyWorktreeIncludeFiles
        set(value) {
            state.copyWorktreeIncludeFiles = value
        }

    /** The configured `kiro-cli` path, or an empty string when it is not set. See [State.kiroCliPath]. */
    var kiroCliPath: String
        get() = state.kiroCliPath.orEmpty()
        set(value) {
            state.kiroCliPath = value.trim()
        }

    /** The user's Specy Plan and Clarify instructions, or an empty string for the shipped ones. See [State.specyPlanInstructions]. */
    var specyPlanInstructions: String
        get() = state.specyPlanInstructions.orEmpty()
        set(value) {
            state.specyPlanInstructions = value
        }

    /** The user's Specy Implement instructions, or an empty string for the shipped ones. See [State.specyImplementInstructions]. */
    var specyImplementInstructions: String
        get() = state.specyImplementInstructions.orEmpty()
        set(value) {
            state.specyImplementInstructions = value
        }

    /** Whether Visual Git includes remote-tracking branches. See [State.visualGitShowRemoteBranches]. */
    var visualGitShowRemoteBranches: Boolean
        get() = state.visualGitShowRemoteBranches
        set(value) {
            state.visualGitShowRemoteBranches = value
        }

    /** Whether the Visual Git commit table shows the Commit column. See [State.visualGitShowCommitHashes]. */
    var visualGitShowCommitHashes: Boolean
        get() = state.visualGitShowCommitHashes
        set(value) {
            state.visualGitShowCommitHashes = value
        }

    /** Whether the Visual Git history is in ancestor order. See [State.visualGitUseAncestorOrdering]. */
    var visualGitUseAncestorOrdering: Boolean
        get() = state.visualGitUseAncestorOrdering
        set(value) {
            state.visualGitUseAncestorOrdering = value
        }

    /** The saved Graph column width in logical dp. See [State.visualGitGraphColumnWidthDp]. */
    var visualGitGraphColumnWidthDp: Int
        get() = state.visualGitGraphColumnWidthDp
        set(value) {
            state.visualGitGraphColumnWidthDp = value
        }

    /** The saved Date column width in logical dp. See [State.visualGitCommitDateColumnWidthDp]. */
    var visualGitCommitDateColumnWidthDp: Int
        get() = state.visualGitCommitDateColumnWidthDp
        set(value) {
            state.visualGitCommitDateColumnWidthDp = value
        }

    /** The saved Author column width in logical dp. See [State.visualGitCommitAuthorColumnWidthDp]. */
    var visualGitCommitAuthorColumnWidthDp: Int
        get() = state.visualGitCommitAuthorColumnWidthDp
        set(value) {
            state.visualGitCommitAuthorColumnWidthDp = value
        }

    /** The saved Commit column width in logical dp. See [State.visualGitCommitHashColumnWidthDp]. */
    var visualGitCommitHashColumnWidthDp: Int
        get() = state.visualGitCommitHashColumnWidthDp
        set(value) {
            state.visualGitCommitHashColumnWidthDp = value
        }

    /**
     * The saved Description column width in logical dp, or zero for automatic sizing. See
     * [State.visualGitCommitDescriptionColumnWidthDp].
     */
    var visualGitCommitDescriptionColumnWidthDp: Int
        get() = state.visualGitCommitDescriptionColumnWidthDp
        set(value) {
            state.visualGitCommitDescriptionColumnWidthDp = value
        }

    /** Whether the Watched Projects table lists only watched projects. See [State.watchedProjectsShowOnlyWatched]. */
    var watchedProjectsShowOnlyWatched: Boolean
        get() = state.watchedProjectsShowOnlyWatched
        set(value) {
            state.watchedProjectsShowOnlyWatched = value
        }

    /** Whether the Notifications tab lists only unread notifications. See [State.notificationsShowOnlyUnread]. */
    var notificationsShowOnlyUnread: Boolean
        get() = state.notificationsShowOnlyUnread
        set(value) {
            state.notificationsShowOnlyUnread = value
        }

    /** Whether the Notifications tab hides notifications from bots. See [State.notificationsFilterOutBots]. */
    var notificationsFilterOutBots: Boolean
        get() = state.notificationsFilterOutBots
        set(value) {
            state.notificationsFilterOutBots = value
        }

    /** Legacy value kept only so existing installs can migrate the URL to a slug; see [organizationUrl]. */
    var organizationUrl: String
        get() = state.organizationUrl.orEmpty()
        set(value) {
            state.organizationUrl = value
        }

    var workspaceSlug: String
        get() = state.workspaceSlug.orEmpty()
        set(value) {
            state.workspaceSlug = value
        }

    /**
     * The pull-request page divider position as the left pane fraction, clamped to
     * [MIN_PR_PAGE_SPLIT_FRACTION]..[MAX_PR_PAGE_SPLIT_FRACTION]. See [State.prPageSplitFraction].
     */
    var prPageSplitFraction: Float
        get() = state.prPageSplitFraction.coerceIn(MIN_PR_PAGE_SPLIT_FRACTION, MAX_PR_PAGE_SPLIT_FRACTION)
        set(value) {
            state.prPageSplitFraction = value.coerceIn(MIN_PR_PAGE_SPLIT_FRACTION, MAX_PR_PAGE_SPLIT_FRACTION)
        }

    /** Normalized absolute path of the folder repositories are checked out into; empty when unset. */
    var projectsDirectory: String
        get() = state.projectsDirectory.orEmpty()
        set(value) {
            state.projectsDirectory = value
        }

    /**
     * Rebuilds the persisted flat map into a list of domain mappings. The map is keyed by repository slug alone, so
     * there is no persisted workspace: each mapping comes back with an empty [WatchedProjectMapping.workspace], which
     * the service layer attaches from the configured slug where a workspace is needed. The local folder path is not
     * persisted either, so each mapping comes back with an empty [WatchedProjectMapping.localFolderPath]; callers that
     * need a real path recompute it from disk (see the Watched Projects bind path). A deterministic sorted order by
     * repository slug is imposed because `BaseState.map()` does not preserve insertion order and every consumer maps by
     * key rather than by position.
     */
    val watchedProjects: List<WatchedProjectMapping>
        get() {
            val mappings = mutableListOf<WatchedProjectMapping>()
            for ((repoSlug, watched) in state.watchedRepos) {
                mappings.add(
                    WatchedProjectMapping(
                        localFolderPath = "",
                        remoteRepoSlug = repoSlug,
                        workspace = "",
                        watched = watched
                    )
                )
            }
            return mappings.sortedBy { mapping -> mapping.remoteRepoSlug }
        }

    fun replaceWatchedProjects(mappings: List<WatchedProjectMapping>) {
        state.watchedRepos.clear()
        for (mapping in mappings) {
            if (state.watchedRepos.containsKey(mapping.remoteRepoSlug)) {
                thisLogger().debug("Duplicate watched project ${mapping.remoteRepoSlug}; last entry wins")
            }
            state.watchedRepos[mapping.remoteRepoSlug] = mapping.watched
        }
    }

    /** A read-only snapshot of the persisted avatar URLs, keyed by repository slug. */
    val repoAvatarUrls: Map<String, String>
        get() = state.repoAvatarUrls.toMap()

    /**
     * Replaces the persisted avatar URLs with [urls], storing only the non-null, non-blank hrefs. Used by the
     * clear-first rescan path, where a fresh configuration means a fresh URL set.
     */
    fun replaceRepoAvatarUrls(urls: Map<String, String?>) {
        state.repoAvatarUrls.clear()
        for ((slug, url) in urls) {
            val trimmed = url?.takeIf { it.isNotBlank() } ?: continue
            state.repoAvatarUrls[slug] = trimmed
        }
    }

    /**
     * Upserts the non-null, non-blank hrefs of [urls], leaving entries not present in [urls] untouched. Used by the
     * carry-over (non-clear-first) Sync path so rediscovered repositories refresh their URL while others are kept.
     */
    fun mergeRepoAvatarUrls(urls: Map<String, String?>) {
        for ((slug, url) in urls) {
            val trimmed = url?.takeIf { it.isNotBlank() } ?: continue
            state.repoAvatarUrls[slug] = trimmed
        }
    }

    /**
     * Clears the watched map AND the avatar-URL map, so every caller (incl.
     * [com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService.resetAll]
     * and [com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService.clearProjectsDirectory]) wipes the avatar
     * URLs for free. Both maps share the same "rebuildable cache keyed by slug" lifecycle.
     */
    fun clearWatchedProjects() {
        state.watchedRepos.clear()
        state.repoAvatarUrls.clear()
    }

    /** Reads the persisted Exclude: checkbox states and dropdown selections of the Pull Requests. */
    fun pullRequestsListFilter(): PullRequestListFilter {
        return PullRequestListFilter(
            excludeResolved = state.pullRequestsExcludeResolved,
            excludeApprovedByMe = state.pullRequestsExcludeApprovedByMe,
            excludeDrafts = state.pullRequestsExcludeDrafts,
            userScope = parseUserScope(stored = state.pullRequestsAuthorScope),
            projectScope = parseProjectScope(stored = state.pullRequestsProjectScope)
        )
    }

    /** Persists the Exclude: checkbox states and dropdown selections of the Pull Requests. */
    fun savePullRequestsListFilter(filter: PullRequestListFilter) {
        state.pullRequestsExcludeResolved = filter.excludeResolved
        state.pullRequestsExcludeApprovedByMe = filter.excludeApprovedByMe
        state.pullRequestsExcludeDrafts = filter.excludeDrafts
        state.pullRequestsAuthorScope = filter.userScope.name
        state.pullRequestsProjectScope = filter.projectScope.name
    }

    /** Reads the persisted PR Kanban board filters. The board always keeps resolved and draft pull requests. */
    fun pullRequestBoardFilter(): PullRequestListFilter {
        return PullRequestListFilter(
            excludeResolved = false,
            excludeApprovedByMe = state.pullRequestBoardExcludeApprovedByMe,
            excludeDrafts = false,
            userScope = parseUserScope(stored = state.pullRequestBoardUserScope),
            projectScope = parseProjectScope(stored = state.pullRequestBoardProjectScope)
        )
    }

    /** Persists only the PR Kanban board's own filter fields; the tool window filter is independent. */
    fun savePullRequestBoardFilter(filter: PullRequestListFilter) {
        state.pullRequestBoardExcludeApprovedByMe = filter.excludeApprovedByMe
        state.pullRequestBoardUserScope = filter.userScope.name
        state.pullRequestBoardProjectScope = filter.projectScope.name
    }

    companion object {
        const val DEFAULT_PR_PAGE_SPLIT_FRACTION = 0.75f
        const val MIN_PR_PAGE_SPLIT_FRACTION = 0.2f
        const val MAX_PR_PAGE_SPLIT_FRACTION = 0.8f

        fun getInstance(): DiffySettings {
            return ApplicationManager.getApplication().service()
        }

        /** Maps a stored [DiffyToolWindowTab] name back to the enum. Unset or unknown values fall back to PullRequests. */
        private fun parseTab(stored: String?): DiffyToolWindowTab {
            return DiffyToolWindowTab.entries.firstOrNull { tab -> tab.name == stored } ?: DiffyToolWindowTab.PullRequests
        }

        /** Maps a stored [PullRequestUserScope] name back to the enum. Unset or unknown values fall back to AssignedToMe. */
        private fun parseUserScope(stored: String?): PullRequestUserScope {
            return PullRequestUserScope.entries.firstOrNull { scope -> scope.name == stored } ?: PullRequestUserScope.AssignedToMe
        }

        /** Maps a stored [PullRequestProjectScope] name back to the enum. Unset or unknown values fall back to AnyProject. */
        private fun parseProjectScope(stored: String?): PullRequestProjectScope {
            return PullRequestProjectScope.entries.firstOrNull { scope -> scope.name == stored }
                ?: PullRequestProjectScope.AnyProject
        }
    }
}