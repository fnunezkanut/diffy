package com.github.fnunezkanut.bbcloud.config

import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.auth.DiffyAuthService
import com.github.fnunezkanut.bbcloud.auth.DiffyAuthenticationMethod
import com.github.fnunezkanut.bbcloud.auth.DiffyCredentialValidator
import com.github.fnunezkanut.bbcloud.auth.OAuthTokens
import com.github.fnunezkanut.bbcloud.bitbucket.AvatarUrlUpgrader
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketWorkspaceClient
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketRepositoryClient
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketWorkspaceClient
import com.github.fnunezkanut.bbcloud.bitbucket.WorkspaceListResult
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.cache.NoOpPullRequestCacheStore
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheStore
import com.github.fnunezkanut.bbcloud.credentials.DiffyCredentialStore
import com.github.fnunezkanut.bbcloud.project.DiffyWatchedProjectsDiscoveryService
import com.github.fnunezkanut.bbcloud.project.WatchedProjectMapping
import com.github.fnunezkanut.bbcloud.project.WatchedProjectsDiscoveryResult
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WatchedProjectsViewModel
import com.github.fnunezkanut.bbcloud.validation.BitbucketWorkspaceValidator
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths

class DiffyConfigurationService(
    private val settings: DiffySettings,
    private val credentialStore: DiffyCredentialStore,
    private val workspaceClient: BitbucketWorkspaceClient,
    private val discoveryService: DiffyWatchedProjectsDiscoveryService,
    private val accessTokenProvider: DiffyAccessTokenProvider,
    private val credentialValidator: DiffyCredentialValidator,
    /** Cleared on a workspace or account change, and told when a watched project stops being watched. Production passes the real cache. */
    private val pullRequestCache: PullRequestCacheStore = NoOpPullRequestCacheStore
) {
    /**
     * Serializes [rescanWatchedProjects] and [registerCheckedOutProject] so the scan triggers (a chosen projects
     * directory, a workspace slug change in [saveOAuthSetup], the Sync button) and a finished checkout queue instead of interleaving their discover-and-write critical
     * section. Without it two concurrent scans could interleave the state rebuild and lose or corrupt the persisted
     * watched map.
     */
    private val rescanMutex = Mutex()

    /**
     * Whether the plugin is fully configured. True only when the workspace slug is set, the projects directory is set
     * and resolves to an existing directory on disk, and the Bitbucket OAuth login is
     * verified working online by [DiffyCredentialValidator]. "Valid directory" means the stored path points to an
     * existing directory (see [isExistingDirectory]), so a stored-but-deleted folder counts as not configured. This is
     * the single source of truth the tool window consults to gate every non-Settings tab behind the centered
     * go-to-settings link.
     *
     * The credential check is an online `GET /2.0/user` whose result is cached for 5 minutes. When Bitbucket cannot be
     * reached, the validator falls back to the last known working method (or treats a stored credential as working), so
     * being offline does not lock the UI; the data requests surface their own errors.
     *
     * The cheap slug and directory checks run first, so the online credential check is skipped entirely when either is
     * missing.
     *
     * The work tree root is no longer a separate configured directory: it is derived as `$projectsDirectory/.worktrees`
     * (see [workTreeDirectoryOrNull]) and is created on demand by the worktree flow, so its prior existence on disk is
     * not required for the plugin to be configured. The projects-directory existence check is therefore the sole
     * directory gate.
     */
    suspend fun isConfigured(): Boolean {
        val slug = storedWorkspaceSlug()
        if (slug.isEmpty()) {
            thisLogger().info("Not configured: no workspace slug")
            return false
        }
        if (!isExistingDirectory(projectsDirectoryOrNull())) {
            thisLogger().info("Not configured: projects directory not set or not an existing directory")
            return false
        }
        if (credentialValidator.workingMethod() == DiffyAuthenticationMethod.None) {
            thisLogger().info("Not configured: no working Bitbucket OAuth login")
            return false
        }
        return true
    }

    /** Whether [path] is set and resolves to an existing directory on disk, mirroring the discovery-service check. */
    private fun isExistingDirectory(path: String?): Boolean {
        if (path.isNullOrEmpty()) {
            return false
        }
        return Files.isDirectory(Paths.get(path))
    }

    /** The working authentication method as verified online (cached), used by the Settings status label. */
    suspend fun authenticationMethod(): DiffyAuthenticationMethod {
        return credentialValidator.workingMethod()
    }

    /** Whether an OAuth login is stored. */
    suspend fun hasStoredOAuthTokens(): Boolean {
        return credentialStore.getOAuthTokens() != null
    }

    /**
     * Persists an OAuth login: stores the [tokens] and sets the [workspaceSlug]. A legacy API token stored by older
     * plugin versions is deleted, since it is no longer used. The access-token provider and the credential validator
     * are notified so the next request and configured check reflect the new session.
     *
     * The watched map is rebuilt only when the workspace slug actually changed (decision 6b): the stored entries are
     * scoped to a workspace, so a credential change on the same workspace keeps them. A slug change empties and rescans.
     */
    suspend fun saveOAuthSetup(workspaceSlug: String, tokens: OAuthTokens): Result<Unit> {
        val normalizedSlug = BitbucketWorkspaceValidator.validate(workspaceSlug).getOrElse { error ->
            thisLogger().info("OAuth setup rejected: invalid workspace slug (${error::class.simpleName})")
            return Result.failure(SaveException.WorkspaceRequired)
        }

        val oauthPreviouslyStored = credentialStore.getOAuthTokens() != null
        val oldSlug = storedWorkspaceSlug()

        credentialStore.saveOAuthTokens(tokens = tokens)
        credentialStore.clearLegacyApiToken()
        settings.workspaceSlug = normalizedSlug
        accessTokenProvider.onOAuthTokensChanged()
        credentialValidator.invalidate()

        val slugChanged = oldSlug != normalizedSlug
        if (slugChanged) {
            pullRequestCache.clear()
        }
        thisLogger().info(
            "OAuth setup saved: workspaceSlug=$normalizedSlug, slugChanged=$slugChanged, oauthPreviouslyStored=$oauthPreviouslyStored"
        )

        // Only a workspace-slug change invalidates the watched map; a pure credential change on the same workspace
        // keeps the existing watched choices, which still refer to the same workspace's repositories.
        if (slugChanged) {
            clearWatchedProjects()
            if (projectsDirectoryOrNull() != null) {
                rescanWatchedProjects(clearFirst = true)
            }
        }

        return Result.success(Unit)
    }

    fun organizationUrlOrNull(): String? {
        val slug = workspaceSlugOrNull() ?: return null
        return "$BITBUCKET_ORGANIZATION_BASE$slug/"
    }

    /**
     * Resolves the configured workspace slug, migrating a legacy stored organization URL to a slug on first read so the
     * URL is only ever derived from the slug. Deliberately not `suspend`: every consumer of [organizationUrlOrNull] is
     * a plain read.
     */
    fun workspaceSlugOrNull(): String? {
        storedWorkspaceSlug().takeIf { it.isNotEmpty() }?.let { return it }
        val legacyUrl = settings.organizationUrl
        val migratedSlug = BitbucketRepositoryUrls.workspaceFromOrganizationUrl(legacyUrl) ?: return null
        thisLogger().info("Migrating stored organization URL to workspace slug: $migratedSlug")
        settings.workspaceSlug = migratedSlug
        return migratedSlug
    }

    suspend fun listWorkspaces(apiToken: String): WorkspaceListResult {
        return workspaceClient.listWorkspaces(apiToken)
    }

    /** The configured projects directory, or null when unset; the Workspace - Watched Projects panel binds it into its folder field. */
    fun projectsDirectoryOrNull(): String? {
        return settings.projectsDirectory.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Stores [absolutePath] trimmed and normalized to an absolute path, so a directory picked through the folder chooser
     * and one typed with relative segments end up as the same stored value, matching the trim [projectsDirectoryOrNull]
     * applies on read. Persisted immediately rather than on Save, because the browse dialog has no later apply step.
     *
     * Also ensures the derived `$projectsDirectory/.worktrees` work tree root exists so it is already in place by the
     * time any PR-open flow runs. The directory is created idempotently and best-effort: a creation failure is logged
     * at `warn` but does not fail the save (the worktree flow re-creates it on demand). See [workTreeDirectoryOrNull].
     *
     * The watched map is emptied here, before the caller triggers a rescan, because the previous entries referred to a
     * different projects directory. The rescan then rebuilds the map from the new directory with every rediscovered
     * repository unwatched by default. Emptying is idempotent, so a caller that also triggers a clear-first rescan does
     * no harm.
     */
    fun saveProjectsDirectory(absolutePath: String) {
        val normalizedPath = Paths.get(absolutePath.trim()).toAbsolutePath().normalize().toString()
        settings.projectsDirectory = normalizedPath
        ensureWorkTreeRootExists()
        clearWatchedProjects()
        thisLogger().info("Projects directory saved: $normalizedPath")
    }

    /**
     * Creates the derived `$projectsDirectory/.worktrees` work tree root when it is derivable, idempotently and
     * best-effort: an [IOException] (permissions, read-only parent, or a non-directory file already at that path) is
     * logged at `warn` and swallowed so callers never fail because of the worktree folder.
     */
    private fun ensureWorkTreeRootExists() {
        val workTreeRoot = workTreeDirectoryOrNull() ?: return
        try {
            Files.createDirectories(Paths.get(workTreeRoot))
            thisLogger().debug("Work tree root ensured at $workTreeRoot")
        } catch (exception: IOException) {
            thisLogger().warn("Could not create the work tree root at $workTreeRoot", exception)
        }
    }

    /**
     * The derived work tree root, `$projectsDirectory/.worktrees`, normalized to an absolute path, or null when no
     * projects directory is set (there is nothing to derive from). The work tree root is no longer a stored setting; it
     * is always derived from the projects directory, so every consumer stays in sync automatically.
     */
    fun workTreeDirectoryOrNull(): String? {
        val projectsDirectory = projectsDirectoryOrNull() ?: return null
        return Paths.get(projectsDirectory).resolve(WORK_TREE_FOLDER_NAME).toAbsolutePath().normalize().toString()
    }

    /**
     * Clears the stored projects directory and all watched project mappings. The workspace slug and OAuth login are
     * kept.
     */
    fun clearProjectsDirectory() {
        settings.projectsDirectory = ""
        clearWatchedProjects()
        thisLogger().info("Projects directory cleared")
    }

    /**
     * Wipes every persisted plugin setting and the stored credentials: the OAuth login, any legacy API token, the workspace slug, the legacy
     * organization URL, the projects directory, and all watched project mappings. The plugin is unconfigured
     * afterwards, so the settings page must be filled in again before the plugin can be used. Called by the settings
     * page's Reset Plugin button, which is the only way to sign out of OAuth. The derived work tree root is not deleted from disk
     * (deleting user-adjacent directories is out of scope); clearing the projects directory is enough for
     * [workTreeDirectoryOrNull] to report null until a projects directory is saved again.
     */
    suspend fun resetAll() {
        credentialStore.clearLegacyApiToken()
        credentialStore.clearOAuthTokens()
        accessTokenProvider.onOAuthTokensChanged()
        credentialValidator.invalidate()
        settings.workspaceSlug = ""
        settings.organizationUrl = ""
        settings.projectsDirectory = ""
        // Unlike the view preferences, the main branch auto-update is part of the setup, so a reset turns it off.
        // Unlike the view preferences, the main branch auto-update is part of the setup, so a reset turns it off.
        settings.autoUpdateMainBranches = false
        // Like the main branch auto-update, the separate pull request work tree branch is part of the setup, so a reset turns it off.
        settings.separatePullRequestWorktreeBranch = false
        // Copying .worktreeinclude into new work trees is on by default, so a reset turns it back on.
        settings.copyWorktreeIncludeFiles = true
        // The kiro-cli path is part of the setup, so a reset clears it; the Settings page autodetects it again.
        settings.kiroCliPath = ""
        // Custom Specy instructions are part of the setup too, so a reset returns them to the shipped ones.
        settings.specyPlanInstructions = ""
        settings.specyImplementInstructions = ""
        // Visual Git's remote branch visibility explicitly returns to its default off, unlike the view filters below.
        settings.visualGitShowRemoteBranches = false
        // Visual Git's commit hash column returns to its default (shown).
        settings.visualGitShowCommitHashes = true
        // Visual Git's history order returns to its default (date order).
        settings.visualGitUseAncestorOrdering = false
        // Visual Git's commit-table columns return to their defaults, with an automatic Description width.
        settings.visualGitGraphColumnWidthDp = 22
        settings.visualGitCommitDateColumnWidthDp = 150
        settings.visualGitCommitAuthorColumnWidthDp = 180
        settings.visualGitCommitHashColumnWidthDp = 70
        settings.visualGitCommitDescriptionColumnWidthDp = 0
        clearWatchedProjects()
        pullRequestCache.clear()
        // The PR list Exclude: filters are view preferences, not setup, so they are intentionally kept across a reset.
        thisLogger().info("Diffy - Bitbucket PR Review plugin settings fully reset")
    }

    /** Reads the persisted Exclude: checkbox states and dropdown selections of the Pull Requests. */
    fun pullRequestsListFilter(): PullRequestListFilter {
        return settings.pullRequestsListFilter()
    }

    /** Reads the PR Kanban board's own persisted filter, independent of the Pull Requests tab. */
    fun pullRequestBoardFilter(): PullRequestListFilter {
        return settings.pullRequestBoardFilter()
    }

    /** Persists the PR Kanban board's own filter without touching the Pull Requests tab filter. */
    fun savePullRequestBoardFilter(filter: PullRequestListFilter) {
        settings.savePullRequestBoardFilter(filter = filter)
        thisLogger().info(
            "PR Kanban filter changed: userScope=${filter.userScope}, " +
                "projectScope=${filter.projectScope}, approvedByMe=${filter.excludeApprovedByMe}"
        )
    }

    /** Persists the Exclude: checkbox states and dropdown selections of the Pull Requests. */
    fun savePullRequestsListFilter(filter: PullRequestListFilter) {
        settings.savePullRequestsListFilter(filter = filter)
        thisLogger().info(
            "Pull Requests filter changed: resolved=${filter.excludeResolved}, userScope=${filter.userScope}, " +
                "projectScope=${filter.projectScope}, approvedByMe=${filter.excludeApprovedByMe}, " +
                "drafts=${filter.excludeDrafts}"
        )
    }

    /** Reads the persisted "Show only watched" checkbox of the Watched Projects tab. */
    fun watchedProjectsShowOnlyWatched(): Boolean {
        return settings.watchedProjectsShowOnlyWatched
    }

    /** Persists the "Show only watched" checkbox of the Watched Projects tab. */
    fun saveWatchedProjectsShowOnlyWatched(showOnlyWatched: Boolean) {
        settings.watchedProjectsShowOnlyWatched = showOnlyWatched
        thisLogger().info("Saved Watched Projects show-only-watched=$showOnlyWatched")
    }

    /**
     * The watched project mappings, or empty when no slug is configured. The persisted map is a flat
     * repository-slug to watched-boolean map (no workspace layer), so this returns every stored entry; the configured
     * workspace slug is attached to each mapping for the callers that need it. The local folder path is not persisted,
     * so each mapping comes back with an empty [WatchedProjectMapping.localFolderPath]; callers that need a real path
     * (the Watched Projects table and the open-local-checkout path) use [watchedProjectsForCurrentWorkspaceWithLocalPaths]
     * instead, which recomputes the path from disk without a Bitbucket API call. The method name is historical; there
     * is no longer a per-workspace filter because the map only ever holds the current configuration's repositories.
     */
    fun watchedProjectsForCurrentWorkspace(): List<WatchedProjectMapping> {
        val slug = workspaceSlugOrNull() ?: return emptyList()
        return storedWatchedProjectsWithinLimit().map { mapping -> mapping.copy(workspace = slug) }
    }

    /**
     * The stored watched projects with at most [WatchedProjectsViewModel.MAX_WATCHED_PROJECTS] flagged watched. Settings
     * written before the limit existed can hold more, so the excess is trimmed here: the first entries in stored (slug)
     * order keep their flag and the rest are set unwatched. A trim is persisted once, so later reads return the
     * already-trimmed list.
     */
    private fun storedWatchedProjectsWithinLimit(): List<WatchedProjectMapping> {
        val stored = settings.watchedProjects
        val trimmed = clampWatchedProjects(stored)
        if (trimmed != stored) {
            replaceWatchedProjects(trimmed)
            thisLogger().info("Trimmed watched projects to the first ${WatchedProjectsViewModel.MAX_WATCHED_PROJECTS}")
        }
        return trimmed
    }

    private fun clampWatchedProjects(mappings: List<WatchedProjectMapping>): List<WatchedProjectMapping> {
        var watchedSoFar = 0
        return mappings.map { mapping ->
            if (!mapping.watched) {
                mapping
            } else if (watchedSoFar < WatchedProjectsViewModel.MAX_WATCHED_PROJECTS) {
                watchedSoFar++
                mapping
            } else {
                mapping.copy(watched = false)
            }
        }
    }

    /**
     * The watched project mappings, each with its [WatchedProjectMapping.localFolderPath] recomputed from disk. The
     * local folder path is not persisted, so it is resolved by checking `<projectsDirectory>/<repoSlug>` for a matching
     * Bitbucket Cloud checkout (see [DiffyWatchedProjectsDiscoveryService.resolveLocalFolderPath]). This runs no
     * Bitbucket API call, so it is safe to call on bind after an IDE restart. A mapping whose folder cannot be resolved
     * keeps an empty path, which the table renders as a blank cell and the checkout resolver treats as a missing
     * folder. The configured workspace slug is still needed by the resolver for the origin-remote match, so it is read
     * here even though it is no longer a persistence key.
     */
    fun watchedProjectsForCurrentWorkspaceWithLocalPaths(): List<WatchedProjectMapping> {
        val slug = workspaceSlugOrNull() ?: return emptyList()
        val projectsDirectory = projectsDirectoryOrNull()
        return storedWatchedProjectsWithinLimit()
            .map { mapping ->
                val resolvedPath = if (projectsDirectory == null) {
                    ""
                } else {
                    discoveryService.resolveLocalFolderPath(
                        projectsDirectory = projectsDirectory,
                        configuredWorkspaceSlug = slug,
                        repoSlug = mapping.remoteRepoSlug
                    )
                }
                mapping.copy(workspace = slug, localFolderPath = resolvedPath)
            }
    }

    /**
     * The persisted avatar/icon URL of each watched repository, keyed by repository slug. Read from plugin storage
     * with no Bitbucket API call: the map is written only on a Sync/rescan and is already scoped to the single current
     * configuration, mirroring [watchedProjectsForCurrentWorkspace]. The Watched Projects tab binds these URLs into its
     * in-memory image cache; repositories without an avatar are simply absent and render a neutral placeholder.
     */
    fun repoAvatarUrlsForCurrentWorkspace(): Map<String, String> {
        val urls = settings.repoAvatarUrls
        thisLogger().debug("Read ${urls.size} persisted repository avatar URLs")
        return urls
    }

    /** Caches a verified repository avatar URL for reuse by the Workspace and Watched Projects views. */
    fun cacheRepoAvatarUrl(repoSlug: String, avatarUrl: String?) {
        if (repoSlug.isBlank() || avatarUrl.isNullOrBlank()) {
            return
        }
        settings.mergeRepoAvatarUrls(mapOf(repoSlug to avatarUrl))
        thisLogger().debug("Cached repository avatar URL for $repoSlug")
    }

    /**
     * The absolute path of the local checkout of [repoSlug] under the configured projects directory, or an empty
     * string when no such checkout is available. The Workspace PR tabs' Repository-cell click uses this to decide
     * between opening the local project and browsing the repository's Bitbucket web page.
     *
     * Resolution is filesystem-only, so it is safe to call on the EDT and runs no Bitbucket API call: the configured
     * workspace slug and projects directory are read, and `<projectsDirectory>/<repoSlug>` is accepted only when it is
     * a Bitbucket Cloud checkout of the configured workspace (see
     * [DiffyWatchedProjectsDiscoveryService.resolveLocalFolderPath]). An unset workspace slug or projects directory,
     * a missing folder, or a folder whose origin remote names a different workspace all resolve to an empty string.
     */
    fun localCheckoutPathForRepo(repoSlug: String): String {
        val slug = workspaceSlugOrNull()
        val projectsDirectory = projectsDirectoryOrNull()
        if (slug == null || projectsDirectory == null) {
            thisLogger().debug("No local checkout for $repoSlug: workspace slug or projects directory is not set")
            return ""
        }
        val resolvedPath = discoveryService.resolveLocalFolderPath(
            projectsDirectory = projectsDirectory,
            configuredWorkspaceSlug = slug,
            repoSlug = repoSlug
        )
        if (resolvedPath.isEmpty()) {
            thisLogger().debug("No local checkout resolved for $repoSlug under $projectsDirectory")
        } else {
            thisLogger().debug("Resolved local checkout for $repoSlug at $resolvedPath")
        }
        return resolvedPath
    }

    /**
     * Adds a freshly cloned repository to the watched map, watched when fewer than
     * [WatchedProjectsViewModel.MAX_WATCHED_PROJECTS] projects are watched, otherwise unwatched. Runs under
     * [rescanMutex] so it cannot interleave with a Sync or a configuration change.
     */
    suspend fun registerCheckedOutProject(repoSlug: String, avatarUrl: String?): CheckedOutProjectRegistration {
        return rescanMutex.withLock {
            val slug = workspaceSlugOrNull()
            val projectsDirectory = projectsDirectoryOrNull()
            if (slug == null || projectsDirectory == null) {
                thisLogger().info("Cannot add checked-out project $repoSlug: workspace or projects directory not configured")
                return@withLock CheckedOutProjectRegistration.NotConfigured
            }
            if (localCheckoutPathForRepo(repoSlug = repoSlug).isEmpty()) {
                thisLogger().info("Checked-out project $repoSlug is not a Bitbucket checkout of the workspace; not added to Watched Projects")
                return@withLock CheckedOutProjectRegistration.NotResolvable
            }
            val stored = settings.watchedProjects
            val alreadyWatched = stored.any { mapping -> mapping.remoteRepoSlug == repoSlug && mapping.watched }
            val watched = alreadyWatched || stored.count { mapping -> mapping.watched } < WatchedProjectsViewModel.MAX_WATCHED_PROJECTS
            val others = stored.filterNot { mapping -> mapping.remoteRepoSlug == repoSlug }
            replaceWatchedProjects(
                mappings = others + WatchedProjectMapping(localFolderPath = "", remoteRepoSlug = repoSlug, workspace = slug, watched = watched)
            )
            cacheRepoAvatarUrl(repoSlug = repoSlug, avatarUrl = AvatarUrlUpgrader.upgrade(avatarUrl) ?: avatarUrl)
            thisLogger().info("Added checked-out project $repoSlug to Watched Projects (watched=$watched)")
            if (watched) {
                CheckedOutProjectRegistration.Watched
            } else {
                CheckedOutProjectRegistration.AddedUnwatchedLimitReached
            }
        }
    }

    /** The repository slugs whose watched flag is on; these are the only ones whose PRs are listed. */
    fun watchedRepoSlugsForCurrentWorkspace(): List<String> {
        return watchedProjectsForCurrentWorkspace()
            .filter { mapping -> mapping.watched }
            .map { mapping -> mapping.remoteRepoSlug }
    }

    /** Sets the watched flag of the entry identified by repository slug, leaving the other entries as they are. */
    fun setWatched(mapping: WatchedProjectMapping, watched: Boolean) {
        val updated = settings.watchedProjects.map { stored ->
            if (stored.remoteRepoSlug == mapping.remoteRepoSlug) {
                stored.copy(watched = watched)
            } else {
                stored
            }
        }
        replaceWatchedProjects(updated)
        thisLogger().info("Watched project ${mapping.remoteRepoSlug} set to watched=$watched")
    }

    /** Sets the watched flag of every stored entry. */
    fun setAllWatched(watched: Boolean) {
        val updated = settings.watchedProjects.map { stored -> stored.copy(watched = watched) }
        replaceWatchedProjects(updated)
        thisLogger().info("All watched projects set to watched=$watched")
    }

    fun replaceWatchedProjects(mappings: List<WatchedProjectMapping>) {
        // Read the previous set before the write, so the repositories that stop being watched can be found.
        val previouslyWatched = watchedSlugsOf(mappings = settings.watchedProjects)
        settings.replaceWatchedProjects(mappings)
        dropListingsForUnwatched(repoSlugs = previouslyWatched - watchedSlugsOf(mappings = mappings))
        thisLogger().info("Watched projects replaced: ${mappings.size} entries")
    }

    fun clearWatchedProjects() {
        val previouslyWatched = watchedSlugsOf(mappings = settings.watchedProjects)
        settings.clearWatchedProjects()
        dropListingsForUnwatched(repoSlugs = previouslyWatched)
        thisLogger().info("Watched projects cleared")
    }

    private fun watchedSlugsOf(mappings: List<WatchedProjectMapping>): Set<String> {
        return mappings.filter { mapping -> mapping.watched }.map { mapping -> mapping.remoteRepoSlug }.toSet()
    }

    /** A repository that stops being watched must not show its reviewing listing from the cache. Its entries stay cached. */
    private fun dropListingsForUnwatched(repoSlugs: Set<String>) {
        if (repoSlugs.isEmpty()) {
            return
        }
        val workspace = workspaceSlugOrNull() ?: return
        repoSlugs.forEach { repoSlug ->
            pullRequestCache.dropListingsForRepo(workspace = workspace, repoSlug = repoSlug)
        }
    }

    /**
     * Scans the projects directory and writes the result to the persisted flat watched map.
     *
     * The whole discover-and-write section runs under [rescanMutex] so overlapping triggers (a chosen directory, a
     * workspace slug change, the Sync button) queue rather than interleave. [saveOAuthSetup] and
     * [saveProjectsDirectory]-driven flows call this once and never hold the mutex itself, so there is no re-entrancy
     * or deadlock.
     *
     * [clearFirst] selects between two modes:
     * - `true` (a configuration change: the projects directory or workspace slug changed): the map is
     *   emptied BEFORE discovery and the scanned mappings are written with their default (unwatched) flags, because the
     *   old watched choices referred to a different directory or workspace. On `VerifyFailed` or
     *   `ProjectsDirectoryUnreadable` the map is left empty, since the user explicitly asked to empty first on a config
     *   change; there are no stale entries to preserve.
     * - `false` (a manual Sync with no configuration change): the previous watched flags are carried over for
     *   rediscovered repositories and the previous mappings are preserved on a transient `VerifyFailed` /
     *   `ProjectsDirectoryUnreadable`, so a briefly offline mount or an `IOException` from the directory listing does
     *   not destroy the user's watched choices.
     */
    suspend fun rescanWatchedProjects(clearFirst: Boolean = false): WatchedProjectsDiscoveryResult {
        return rescanMutex.withLock {
            val projectsDirectory = projectsDirectoryOrNull()
            val workspaceSlug = workspaceSlugOrNull()
            val apiToken = accessTokenProvider.bearerTokenOrNull()

            if (projectsDirectory.isNullOrEmpty() || workspaceSlug.isNullOrEmpty() || apiToken.isNullOrEmpty()) {
                thisLogger().info("Cannot rescan watched projects: not configured")
                return@withLock WatchedProjectsDiscoveryResult.NotConfigured
            }

            // On a configuration change the old selections no longer apply; empty the map before discovery so a
            // failed verify leaves nothing stale behind. The carry-over map is captured before the clear.
            val carriedWatchedBySlug = settings.watchedProjects.associate { mapping ->
                mapping.remoteRepoSlug to mapping.watched
            }
            if (clearFirst) {
                clearWatchedProjects()
                pullRequestCache.clear()
            }

            val result = discoveryService.discover(
                projectsDirectory = projectsDirectory,
                configuredWorkspaceSlug = workspaceSlug,
                apiToken = apiToken
            )

            when (result) {
                is WatchedProjectsDiscoveryResult.Success -> {
                    val mappings = if (clearFirst) {
                        result.mappings
                    } else {
                        withCarriedWatchedFlags(scanned = result.mappings, carriedWatchedBySlug = carriedWatchedBySlug)
                    }
                    replaceWatchedProjects(mappings)
                    // Persist the avatar URLs harvested from the same repo-existence call. On a config change
                    // (clearFirst) the URL set is replaced wholesale; on a manual Sync it is merged so rediscovered
                    // repositories refresh their URL and untouched ones are preserved.
                    if (clearFirst) {
                        settings.replaceRepoAvatarUrls(result.avatarUrlBySlug)
                    } else {
                        settings.mergeRepoAvatarUrls(result.avatarUrlBySlug)
                    }
                    thisLogger().debug("Persisted ${result.avatarUrlBySlug.size} repository avatar URLs")
                }
                is WatchedProjectsDiscoveryResult.VerifyFailed -> {
                    if (clearFirst) {
                        thisLogger().warn("Watched projects verification failed after a config change; map left empty")
                    } else {
                        thisLogger().warn("Watched projects verification failed; keeping previous mappings")
                    }
                }
                is WatchedProjectsDiscoveryResult.ProjectsDirectoryUnreadable -> {
                    if (clearFirst) {
                        thisLogger().warn("Projects directory unreadable after a config change; map left empty")
                    } else {
                        // A transient read failure must not destroy persisted watched state; keep the previous
                        // mappings and let the UI surface its warning.
                        thisLogger().warn("Projects directory unreadable; keeping previous watched mappings")
                    }
                }
                is WatchedProjectsDiscoveryResult.NotConfigured -> {
                    // Already handled above
                }
            }

            result
        }
    }

    /**
     * The mappings to store after a manual Sync: the [scanned] mappings with their watched flag carried over from
     * [carriedWatchedBySlug].
     *
     * A scanned entry keeps the watched flag it had before the scan when the same repository slug is already stored, so
     * a Sync must not flip a user's watched choices back on or off. A scanned entry without a stored match keeps its own
     * (unwatched by default) flag, so newly discovered projects come in unchecked. Carry-over is keyed by repository
     * slug, matching the flat persisted map.
     */
    private fun withCarriedWatchedFlags(scanned: List<WatchedProjectMapping>, carriedWatchedBySlug: Map<String, Boolean>): List<WatchedProjectMapping> {
        return scanned.map { mapping ->
            val storedWatched = carriedWatchedBySlug[mapping.remoteRepoSlug] ?: mapping.watched
            mapping.copy(watched = storedWatched)
        }
    }

    private fun storedWorkspaceSlug(): String {
        return settings.workspaceSlug.trim()
    }

    sealed class SaveException : Exception() {
        data object WorkspaceRequired : SaveException()
    }

    companion object {
        private const val BITBUCKET_ORGANIZATION_BASE = "https://bitbucket.org/"

        /** The hidden folder name under the projects directory that holds per-pull-request git worktrees. */
        private const val WORK_TREE_FOLDER_NAME = ".worktrees"

        fun getInstance(): DiffyConfigurationService {
            val application = ApplicationManager.getApplication()
            val discoveryService = DiffyWatchedProjectsDiscoveryService(OkHttpBitbucketRepositoryClient())
            val authService = DiffyAuthService.getInstance()
            return DiffyConfigurationService(
                settings = DiffySettings.getInstance(),
                credentialStore = application.service<DiffyCredentialStore>(),
                workspaceClient = OkHttpBitbucketWorkspaceClient(),
                discoveryService = discoveryService,
                accessTokenProvider = authService,
                credentialValidator = authService.credentialValidator,
                pullRequestCache = DiffyPullRequestCache.getInstance()
            )
        }
    }
}