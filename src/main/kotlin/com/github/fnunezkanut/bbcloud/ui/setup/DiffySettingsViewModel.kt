package com.github.fnunezkanut.bbcloud.ui.setup

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.DiffyBuildInfo
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAuthenticationMethod
import com.github.fnunezkanut.bbcloud.auth.DiffyOAuthLoginService
import com.github.fnunezkanut.bbcloud.auth.OAuthLoginResult
import com.github.fnunezkanut.bbcloud.auth.OAuthLoginState
import com.github.fnunezkanut.bbcloud.auth.OAuthTokens
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyMainBranchAutoUpdateService
import com.github.fnunezkanut.bbcloud.git.MainBranchAutoUpdateControl
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliStatusService
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLocator
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginProbe
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliMinimumVersion
import com.github.fnunezkanut.bbcloud.kiro.KiroCliProbe
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSettings
import com.github.fnunezkanut.bbcloud.kiro.KiroCliStatus
import com.github.fnunezkanut.bbcloud.kiro.ProcessKiroCliLoginProbe
import com.github.fnunezkanut.bbcloud.kiro.ProcessKiroCliProbe
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.github.fnunezkanut.bbcloud.ui.air.AirChatBridge
import com.github.fnunezkanut.bbcloud.ui.main.DiffyRepositoryImageLoader
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadInstructionTemplate
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadInstructionsStore
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/**
 * Holds Settings state and coordinates persistence without depending on Swing or Compose UI components.
 *
 * Dialog callbacks are supplied by the hosting UI so the workspace chooser and reset confirmation remain platform
 * dialogs while all save/reset decisions stay testable and independent of the rendered screen.
 */
class DiffySettingsViewModel(
    private val configurationService: DiffyConfigurationService,
    private val coroutineScope: CoroutineScope,
    private val oauthLoginService: DiffyOAuthLoginService,
    private val onSaveSuccess: () -> Unit,
    /** Called after Reset Plugin has wiped the stored OAuth login and every other plugin setting. */
    private val onTokenReset: () -> Unit,
    private val onExternalAuthChanged: () -> Unit,
    private val onProjectsDirectoryChosenCallback: (String) -> Unit,
    private val chooseWorkspace: (slugs: List<String>, preselectedSlug: String) -> String?,
    private val confirmReset: () -> Boolean,
    /** Resolved when used, so unit tests never touch the IDE application. */
    private val mainBranchAutoUpdate: () -> MainBranchAutoUpdateControl = { DiffyMainBranchAutoUpdateService.getInstance() },
    /** Resolved when Settings opens, so unit tests never touch the IDE application. */
    private val airPluginAvailability: () -> Boolean = { AirChatBridge.isAvailable() },
    /** Reads [DiffySettings] only when used, so building the view model touches no service. */
    private val kiroCliSettings: KiroCliSettings = KiroCliSettings.production(),
    private val kiroCliProbe: KiroCliProbe = ProcessKiroCliProbe(),
    private val detectKiroCli: () -> Path? = { KiroCliLocator.detectInstalled() },
    /** Called after the kiro-cli path changed, so the cached status of the Plan -> PR workflow is checked again. */
    private val onKiroCliChanged: () -> Unit = { DiffyKiroCliStatusService.getInstance().refresh() },
    private val kiroLoginProbe: KiroCliLoginProbe = ProcessKiroCliLoginProbe(),
    /** Called after Settings checked the Kiro login, so an open Specy page sees the same result. */
    private val onKiroLoginChecked: () -> Unit = { DiffyKiroCliStatusService.getInstance().refreshLogin(force = true) },
    private val ioContext: CoroutineContext = Dispatchers.IO,
    /** Reads [DiffySettings] only when used, so building the view model touches no service. */
    private val specyInstructionsStore: () -> WorkThreadInstructionsStore = {
        WorkThreadInstructionsStore(settings = DiffySettings.getInstance())
    }
) {
    val state: MutableState<SettingsUiState> = mutableStateOf(
        SettingsUiState(
            pluginVersionFooter = SetupFooterText.build(resolvePluginVersion()),
            isAirPluginAvailable = airPluginAvailability()
        )
    )

    // True while this view model owns the active OAuth login, so it does not react to its own finish as "external".
    private var ownsLogin = false

    // The newest kiro-cli check; an older one is cancelled so only the latest result is shown.
    private var kiroCliJob: Job? = null

    // The Kiro login check started by Check again; a new kiro-cli check cancels it.
    private var kiroLoginJob: Job? = null

    init {
        // Mirror the application-level login state so every project's settings page shows the same progress and can
        // cancel it (decision 13b). A finish or cancel started elsewhere refreshes this tab's status.
        coroutineScope.launch {
            oauthLoginService.state.collect { loginState ->
                mirrorLoginState(loginState = loginState)
            }
        }
    }

    private fun mirrorLoginState(loginState: OAuthLoginState) {
        when (loginState) {
            is OAuthLoginState.InProgress -> {
                state.value = state.value.copy(
                    isOAuthLoginInProgress = true,
                    oauthBrowserFallbackUrl = loginState.browserLaunchFailedUrl
                )
            }
            is OAuthLoginState.Idle -> {
                state.value = state.value.copy(isOAuthLoginInProgress = false, oauthBrowserFallbackUrl = null)
                if (!ownsLogin) {
                    onExternalAuthChanged()
                }
            }
            is OAuthLoginState.Finished -> {
                state.value = state.value.copy(isOAuthLoginInProgress = false, oauthBrowserFallbackUrl = null)
                if (!ownsLogin) {
                    onExternalAuthChanged()
                }
            }
        }
    }

    /**
     * Re-reads persisted Settings values when the settings page opens and after each change.
     *
     * A successful OAuth login re-binds the settings page (see DiffyToolsConfigurable). The OAuth message is retained
     * across a re-bind so the user can still read it.
     */
    fun bindSettingsState(hasOAuthTokens: Boolean, workingMethod: DiffyAuthenticationMethod) {
        coroutineScope.launch {
            val projectsDirectory = configurationService.projectsDirectoryOrNull()
            val workspaceSlug = configurationService.workspaceSlugOrNull()
            state.value = state.value.copy(
                hasOAuthTokens = hasOAuthTokens,
                workingMethod = workingMethod,
                projectsDirectory = projectsDirectory,
                workspaceSlug = workspaceSlug,
                isBusy = false
            )
        }
    }

    /** Whether pull request diffs in a work tree are editable ("Make pull request diffs editable" on Settings). */
    fun isEditableDiffsEnabled(): Boolean {
        return DiffySettings.getInstance().editableSourceSideInDiffs
    }

    /** Persists the "Make pull request diffs editable" choice at once. */
    fun onEditableDiffsChanged(enabled: Boolean) {
        LOG.info("User changed 'Make pull request diffs editable' on Settings: enabled=$enabled")
        DiffySettings.getInstance().editableSourceSideInDiffs = enabled
    }

    /** Whether the main branch of each watched project is kept up to date ("Auto-update main branches" on Settings). */
    fun isAutoUpdateMainBranchesEnabled(): Boolean {
        return DiffySettings.getInstance().autoUpdateMainBranches
    }

    /** Persists the "Auto-update main branches" choice at once and starts or stops the background job. */
    fun onAutoUpdateMainBranchesChanged(enabled: Boolean) {
        LOG.info("User changed 'Auto-update main branches' on Settings: enabled=$enabled")
        DiffySettings.getInstance().autoUpdateMainBranches = enabled
        mainBranchAutoUpdate().onSettingChanged(enabled = enabled)
    }

    /** Persists the "Use a separate local branch for pull request work trees" choice at once. */
    fun onSeparatePullRequestWorktreeBranchChanged(enabled: Boolean) {
        LOG.info("User changed 'Use a separate local branch for pull request work trees' on Settings: enabled=$enabled")
        DiffySettings.getInstance().separatePullRequestWorktreeBranch = enabled
    }

    /** Whether new pull request work trees use their own local branch ("Use a separate local branch..." on Settings). */
    fun isSeparatePullRequestWorktreeBranchEnabled(): Boolean {
        return DiffySettings.getInstance().separatePullRequestWorktreeBranch
    }

    /** Persists the "Copy files listed in .worktreeinclude into new work trees" choice at once. */
    fun onCopyWorktreeIncludeFilesChanged(enabled: Boolean) {
        LOG.info("User changed 'Copy .worktreeinclude files into new work trees' on Settings: enabled=$enabled")
        DiffySettings.getInstance().copyWorktreeIncludeFiles = enabled
    }

    /** Whether new work trees receive the local files matched by the source clone's `.worktreeinclude`. */
    fun isCopyWorktreeIncludeFilesEnabled(): Boolean {
        return DiffySettings.getInstance().copyWorktreeIncludeFiles
    }

    /**
     * Loads the kiro-cli section when the page opens: stores the detected path when none is set, then checks the path.
     */
    fun loadKiroCli() {
        runKiroCliCheck(changed = false) {
            val detected = kiroCliSettings.autodetectIfUnset()
            if (detected != null) {
                LOG.info("Autodetected kiro-cli for Settings")
            }
            detected != null
        }
    }

    /** Persists a path typed into the kiro-cli field at once (the page has no Apply), then checks it. */
    fun onKiroCliPathEdited(path: String) {
        LOG.info("User changed the kiro-cli path on Settings")
        runKiroCliCheck(changed = true) {
            kiroCliSettings.store(path = path)
            true
        }
    }

    /** Persists the file picked with Browse..., then checks it. */
    fun onKiroCliBrowseChosen(path: String) {
        LOG.info("User chose the kiro-cli executable with Browse on Settings")
        runKiroCliCheck(changed = true) {
            kiroCliSettings.store(path = path)
            true
        }
    }

    /** Detects kiro-cli again. A found path is stored; when nothing is found the stored path is kept. */
    fun onKiroCliDetectClicked() {
        LOG.info("User clicked Detect for kiro-cli on Settings")
        runKiroCliCheck(changed = true) {
            val detected = detectKiroCli()
            if (detected == null) {
                LOG.info("Detect found no kiro-cli; keeping the stored path")
                false
            } else {
                kiroCliSettings.store(path = detected.toString())
                true
            }
        }
    }

    /** The Check again link of the Kiro login line: checks the login of the current kiro-cli again. */
    fun onKiroLoginCheckAgainClicked() {
        LOG.info("User clicked Check again for the Kiro login on Settings")
        val status = state.value.kiroCliStatus
        kiroLoginJob?.cancel()
        kiroLoginJob = coroutineScope.launch {
            try {
                checkKiroLogin(status = status, notifyStatusService = true)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Checking the Kiro login on Settings failed", exception)
                state.value = state.value.copy(kiroLogin = KiroCliLoginStatus.CheckFailed)
            }
        }
    }

    /** Checks the Kiro login for a supported kiro-cli [status]; any other status leaves the login Unknown. */
    private suspend fun checkKiroLogin(status: KiroCliStatus, notifyStatusService: Boolean) {
        if (status !is KiroCliStatus.Found || !KiroCliMinimumVersion.isSupported(status = status)) {
            state.value = state.value.copy(kiroLogin = KiroCliLoginStatus.Unknown)
            return
        }
        state.value = state.value.copy(kiroLogin = KiroCliLoginStatus.Checking)
        val login = withContext(ioContext) {
            kiroLoginProbe.probe(path = status.path)
        }
        state.value = state.value.copy(kiroLogin = login)
        if (notifyStatusService) {
            onKiroLoginChecked()
        }
    }

    /**
     * Runs [update] (which returns whether the stored path changed) off the UI thread, then probes the stored path and
     * publishes the path and status. [changed] forces the cached workflow status to refresh.
     */
    private fun runKiroCliCheck(changed: Boolean, update: () -> Boolean) {
        kiroCliJob?.cancel()
        kiroLoginJob?.cancel()
        state.value = state.value.copy(kiroCliStatus = KiroCliStatus.Checking, kiroLogin = KiroCliLoginStatus.Unknown)
        kiroCliJob = coroutineScope.launch {
            try {
                var refreshedStatusService = false
                val (path, status) = withContext(ioContext) {
                    val pathChanged = update()
                    val storedPath = kiroCliSettings.storedPath()
                    if (changed || pathChanged) {
                        onKiroCliChanged()
                        refreshedStatusService = true
                    }
                    storedPath to kiroCliProbe.probe(path = storedPath)
                }
                state.value = state.value.copy(kiroCliPath = path, kiroCliStatus = status)
                // A refreshed status service checks the login itself.
                checkKiroLogin(status = status, notifyStatusService = !refreshedStatusService)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Checking kiro-cli on Settings failed", exception)
                state.value = state.value.copy(
                    kiroCliStatus = KiroCliStatus.Failed(path = state.value.kiroCliPath, exitCode = null)
                )
            }
        }
    }

    /**
     * Maps a resolve outcome to the matching bundle message, or delegates to the workspace chooser. [onResolved] runs
     * with the chosen workspace slug; [onError] shows a message; [unauthorizedMessage] is used for an Unauthorized
     * outcome (the missing-scopes message, since the OAuth tokens are not saved).
     */
    private suspend fun applyResolution(
        resolution: WorkspaceResolution,
        onResolved: suspend (String) -> Unit,
        onError: (String) -> Unit,
        unauthorizedMessage: String
    ) {
        when (resolution) {
            is WorkspaceResolution.Resolved -> {
                LOG.info("Setup auto-selected the only accessible workspace: workspaceSlug=${resolution.slug}")
                onResolved(resolution.slug)
            }

            is WorkspaceResolution.NeedsConfirmation -> {
                LOG.debug("Offering ${resolution.slugs.size} Bitbucket workspaces")
                val chosenSlug = chooseWorkspace(resolution.slugs, resolution.preselectedSlug)
                if (chosenSlug == null) {
                    LOG.info("Setup cancelled at the workspace chooser")
                    setBusy(false)
                    return
                }
                LOG.info("Setup confirmed: workspaceSlug=$chosenSlug")
                onResolved(chosenSlug)
            }

            WorkspaceResolution.NoneAccessible -> {
                LOG.info("Setup aborted: the login has no accessible workspaces")
                onError(DiffyBundle.message("setup.workspaces.empty"))
            }

            WorkspaceResolution.Unauthorized -> {
                LOG.info("Setup aborted: the access token was rejected by Bitbucket")
                onError(unauthorizedMessage)
            }

            is WorkspaceResolution.Failed -> {
                LOG.warn("Failed to list Bitbucket workspaces", resolution.cause)
                onError(DiffyBundle.message("setup.workspaces.error.failed"))
            }
        }
    }

    /** Starts the OAuth login flow; progress and the result are mirrored from the application login service. */
    fun onOAuthLoginClicked() {
        LOG.info("User clicked Authenticate with Bitbucket oauth login on Settings")
        if (state.value.isOAuthLoginInProgress || state.value.isBusy) {
            LOG.info("Ignoring OAuth login click: a login or save is already in progress")
            return
        }
        state.value = state.value.copy(
            isBusy = true,
            oauthMessage = DiffyBundle.message("setup.authentication.oauth.waiting"),
            oauthMessageIsError = false
        )
        ownsLogin = true
        val deferred = oauthLoginService.start()
        coroutineScope.launch {
            try {
                when (val result = deferred.await()) {
                    is OAuthLoginResult.Success -> {
                        onOAuthLoginSucceeded(tokens = result.tokens)
                    }
                    is OAuthLoginResult.PortUnavailable -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.portUnavailable", 42424)
                        )
                    }
                    is OAuthLoginResult.BrowserLaunchFailed -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.browser", result.authorizeUrl)
                        )
                    }
                    is OAuthLoginResult.TimedOut -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.timedOut")
                        )
                    }
                    is OAuthLoginResult.Denied -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.denied")
                        )
                    }
                    is OAuthLoginResult.InvalidCallback -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.invalidCallback")
                        )
                    }
                    is OAuthLoginResult.ClientRejected -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.clientRejected")
                        )
                    }
                    is OAuthLoginResult.ExchangeFailed -> {
                        showOAuthError(
                            DiffyBundle.message("setup.authentication.oauth.error.exchangeFailed")
                        )
                    }
                }
            } finally {
                oauthLoginService.acknowledge()
                ownsLogin = false
                setBusy(false)
            }
        }
    }

    private suspend fun onOAuthLoginSucceeded(tokens: OAuthTokens) {
        val resolution = WorkspaceResolutionPolicy.resolve(
            result = configurationService.listWorkspaces(apiToken = tokens.accessToken),
            preferredSlug = configurationService.workspaceSlugOrNull()
        )
        applyResolution(
            resolution = resolution,
            onResolved = { slug -> persistOAuth(workspaceSlug = slug, tokens = tokens) },
            onError = { message -> showOAuthError(message) },
            // The OAuth login succeeded but the consumer lacks the scopes to list workspaces; tokens are not saved.
            unauthorizedMessage = DiffyBundle.message("setup.authentication.oauth.error.scopes")
        )
    }

    private suspend fun persistOAuth(workspaceSlug: String, tokens: OAuthTokens) {
        val result = configurationService.saveOAuthSetup(workspaceSlug = workspaceSlug, tokens = tokens)
        if (result.isSuccess) {
            LOG.info("OAuth setup save succeeded: workspaceSlug=$workspaceSlug")
            state.value = state.value.copy(
                hasOAuthTokens = true,
                workingMethod = DiffyAuthenticationMethod.OAuth,
                workspaceSlug = workspaceSlug,
                // The authenticated state is reported by the persistent AuthenticationStatus line, so the transient
                // OAuth success message is cleared here to avoid showing a duplicate.
                oauthMessage = null,
                oauthMessageIsError = false
            )
            onSaveSuccess()
        } else {
            LOG.warn("Failed to save OAuth setup", result.exceptionOrNull())
            showOAuthError(DiffyBundle.message("setup.error.saveFailed"))
        }
    }

    /** Cancels the running OAuth login; any project may cancel the shared login (decision 13b). */
    fun onOAuthLoginCancelClicked() {
        LOG.info("User clicked Cancel on the Bitbucket oauth login")
        oauthLoginService.cancel()
    }

    fun onResetClicked() {
        LOG.info("User clicked setup Reset")
        if (!confirmReset()) {
            return
        }
        // Cancel any in-flight OAuth login first; the reset removes the stored login.
        oauthLoginService.cancel()
        setBusy(true)
        // resetAll wipes every plugin setting: the OAuth login, workspace slug, projects directory, and
        // watched projects.
        coroutineScope.launch {
            configurationService.resetAll()
            // The reset is the only sign-out, so the images loaded with the old login are dropped too.
            DiffyRepositoryImageLoader.clearIfAvailable()
            // The reset turned the setting off; stop the job and drop its results.
            mainBranchAutoUpdate().onSettingChanged(enabled = false)
            state.value = state.value.copy(
                hasOAuthTokens = false,
                workingMethod = DiffyAuthenticationMethod.None,
                projectsDirectory = null,
                workspaceSlug = null,
                oauthMessage = null,
                oauthMessageIsError = false,
                isBusy = false
            )
            LOG.info("Diffy - Bitbucket PR Review plugin settings reset")
            onTokenReset()
            // The reset cleared the kiro-cli path; detect it again and refresh the cached workflow status.
            // The reset also returned the Specy instructions to the shipped ones.
            refreshSpecyInstructions()
            runKiroCliCheck(changed = true) {
                kiroCliSettings.autodetectIfUnset() != null
            }
        }
    }

    /** The store the Specy instructions editor reads and saves. */
    fun specyInstructionsStore(): WorkThreadInstructionsStore {
        return specyInstructionsStore.invoke()
    }

    /** Shows whether each Specy instructions template is customized; called when Settings opens and after editing. */
    fun refreshSpecyInstructions() {
        val store = specyInstructionsStore.invoke()
        state.value = state.value.copy(
            specyPlanInstructionsCustomized = store.isCustomized(template = WorkThreadInstructionTemplate.Plan),
            specyImplementInstructionsCustomized = store.isCustomized(template = WorkThreadInstructionTemplate.Implement)
        )
    }

    /** Persists and displays a directory selected by the platform folder chooser. */
    fun onProjectsDirectoryChosen(path: String) {
        onProjectsDirectoryChosenCallback(path)
        state.value = state.value.copy(projectsDirectory = configurationService.projectsDirectoryOrNull())
    }

    private fun setBusy(isBusy: Boolean) {
        state.value = state.value.copy(isBusy = isBusy)
    }

    private fun showOAuthError(message: String) {
        state.value = state.value.copy(oauthMessage = message, oauthMessageIsError = true)
    }

    private fun resolvePluginVersion(): String? {
        return DiffyBuildInfo.version() ?: DiffyBundle.message("about.versionUnknown")
    }

    companion object {
        private val LOG = logger<DiffySettingsViewModel>()
    }
}