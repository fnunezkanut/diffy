package com.github.fnunezkanut.bbcloud.ui.setup

import com.github.fnunezkanut.bbcloud.auth.DiffyAuthenticationMethod
import com.github.fnunezkanut.bbcloud.auth.DiffyOAuthLoginService
import com.github.fnunezkanut.bbcloud.auth.OAuthLoginResult
import com.github.fnunezkanut.bbcloud.auth.OAuthLoginState
import com.github.fnunezkanut.bbcloud.auth.OAuthTokens
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketWorkspace
import com.github.fnunezkanut.bbcloud.bitbucket.WorkspaceListResult
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.MainBranchAutoUpdateControl
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

@Tag("unit")
class DiffySettingsViewModelTest {
    private val configurationService = mockk<DiffyConfigurationService>(relaxed = false)

    private val loginState = MutableStateFlow<OAuthLoginState>(OAuthLoginState.Idle)
    private val oauthLoginService = mockk<DiffyOAuthLoginService>(relaxed = true) {
        every { state } returns loginState
    }

    private val mainBranchAutoUpdate = mockk<MainBranchAutoUpdateControl>(relaxed = true)

    private fun oauthTokens(): OAuthTokens {
        return OAuthTokens(
            accessToken = "access",
            refreshToken = "refresh",
            expiresAt = Clock.System.now() + 2.hours
        )
    }

    private fun createViewModel(
        chooseWorkspace: (slugs: List<String>, preselectedSlug: String) -> String? = { _, _ -> null },
        confirmReset: () -> Boolean = { true },
        onExternalAuthChanged: () -> Unit = {},
        isAirPluginAvailable: Boolean = true
    ): DiffySettingsViewModel {
        return DiffySettingsViewModel(
            configurationService = configurationService,
            // Unconfined runs each launch eagerly and synchronously up to the first real suspension; the mocked
            // suspend functions return without suspending, so the whole save/reset chain completes in-line.
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            oauthLoginService = oauthLoginService,
            onSaveSuccess = {},
            onTokenReset = {},
            onExternalAuthChanged = onExternalAuthChanged,
            onProjectsDirectoryChosenCallback = {},
            chooseWorkspace = chooseWorkspace,
            confirmReset = confirmReset,
            mainBranchAutoUpdate = { mainBranchAutoUpdate },
            airPluginAvailability = { isAirPluginAvailable }
        )
    }

    @Nested
    inner class WorkspaceSlug {
        @Test
        fun `bindSettingsState - should populate workspaceSlug and working method from configuration service`() {
            // GIVEN
            every { configurationService.projectsDirectoryOrNull() } returns "/tmp/projects"
            every { configurationService.workspaceSlugOrNull() } returns "acme"
            val viewModel = createViewModel()

            // WHEN
            viewModel.bindSettingsState(
                hasOAuthTokens = true,
                workingMethod = DiffyAuthenticationMethod.OAuth
            )

            // THEN
            assertSoftly {
                viewModel.state.value.workspaceSlug shouldBe "acme"
                viewModel.state.value.authenticationMethod shouldBe DiffyAuthenticationMethod.OAuth
            }
        }

        @Test
        fun `bindSettingsState - should keep the oauth message across a re-bind`() {
            // GIVEN
            every { configurationService.projectsDirectoryOrNull() } returns "/tmp/projects"
            every { configurationService.workspaceSlugOrNull() } returns "acme"
            val viewModel = createViewModel()
            viewModel.state.value = viewModel.state.value.copy(oauthMessage = "kept", oauthMessageIsError = true)

            // WHEN
            viewModel.bindSettingsState(
                hasOAuthTokens = true,
                workingMethod = DiffyAuthenticationMethod.OAuth
            )

            // THEN
            assertSoftly {
                viewModel.state.value.oauthMessage shouldBe "kept"
                viewModel.state.value.oauthMessageIsError shouldBe true
            }
        }

        @Test
        fun `onResetClicked - should set authenticationMethod to None and clear workspaceSlug`() {
            // GIVEN
            coEvery { configurationService.resetAll() } returns Unit
            val viewModel = createViewModel(confirmReset = { true })
            viewModel.state.value = viewModel.state.value.copy(
                hasOAuthTokens = true,
                workingMethod = DiffyAuthenticationMethod.OAuth,
                workspaceSlug = "acme"
            )

            // WHEN
            viewModel.onResetClicked()

            // THEN
            assertSoftly {
                viewModel.state.value.workspaceSlug shouldBe null
                viewModel.state.value.hasOAuthTokens shouldBe false
                viewModel.state.value.authenticationMethod shouldBe DiffyAuthenticationMethod.None
            }
            verify { oauthLoginService.cancel() }
        }

        @Test
        fun `onResetClicked - should stop the main branch auto-update`() {
            // GIVEN
            coEvery { configurationService.resetAll() } returns Unit
            val viewModel = createViewModel(confirmReset = { true })

            // WHEN
            viewModel.onResetClicked()

            // THEN
            verify { mainBranchAutoUpdate.onSettingChanged(enabled = false) }
        }
    }

    @Nested
    inner class AirPluginBanner {
        @Test
        fun `initial state - should show banner when Air is unavailable`() {
            // GIVEN
            val viewModel = createViewModel(isAirPluginAvailable = false)

            // WHEN
            val state = viewModel.state.value

            // THEN
            assertSoftly {
                state.isAirPluginAvailable shouldBe false
                state.showAirPluginBanner shouldBe true
            }
        }

        @Test
        fun `initial state - should hide banner when Air is available`() {
            // GIVEN
            val viewModel = createViewModel(isAirPluginAvailable = true)

            // WHEN
            val state = viewModel.state.value

            // THEN
            assertSoftly {
                state.isAirPluginAvailable shouldBe true
                state.showAirPluginBanner shouldBe false
            }
        }

        @Test
        fun `rebind and reset - should keep Air unavailable`() {
            // GIVEN
            every { configurationService.projectsDirectoryOrNull() } returns null
            every { configurationService.workspaceSlugOrNull() } returns null
            coEvery { configurationService.resetAll() } returns Unit
            val viewModel = createViewModel(isAirPluginAvailable = false)

            // WHEN
            viewModel.bindSettingsState(
                hasOAuthTokens = false,
                workingMethod = DiffyAuthenticationMethod.None
            )
            val afterRebind = viewModel.state.value
            viewModel.onResetClicked()
            val afterReset = viewModel.state.value

            // THEN
            assertSoftly {
                afterRebind.isAirPluginAvailable shouldBe false
                afterRebind.showAirPluginBanner shouldBe true
                afterReset.isAirPluginAvailable shouldBe false
                afterReset.showAirPluginBanner shouldBe true
            }
        }
    }

    @Nested
    inner class OAuthLogin {
        @Test
        fun `onOAuthLoginClicked success with one workspace - should save and clear the oauth message`() {
            // GIVEN
            val tokens = oauthTokens()
            every { oauthLoginService.start() } returns CompletableDeferred(OAuthLoginResult.Success(tokens))
            every { configurationService.workspaceSlugOrNull() } returns "acme"
            coEvery { configurationService.listWorkspaces(any()) } returns
                WorkspaceListResult.Success(listOf(BitbucketWorkspace(slug = "acme", uuid = null)))
            coEvery { configurationService.saveOAuthSetup(any(), any()) } returns Result.success(Unit)
            var saveSuccessCalls = 0
            val viewModel = createViewModel()
            viewModel.state.value // init collector is attached

            // WHEN
            viewModel.onOAuthLoginClicked()

            // THEN
            assertSoftly {
                viewModel.state.value.workspaceSlug shouldBe "acme"
                viewModel.state.value.workingMethod shouldBe DiffyAuthenticationMethod.OAuth
                viewModel.state.value.oauthMessage shouldBe null
                viewModel.state.value.oauthMessageIsError shouldBe false
                viewModel.state.value.isBusy shouldBe false
            }
        }

        @Test
        fun `onOAuthLoginClicked chooser cancel - should save nothing and show no error`() {
            // GIVEN two workspaces so the chooser is consulted, then cancelled
            every { oauthLoginService.start() } returns CompletableDeferred(OAuthLoginResult.Success(oauthTokens()))
            every { configurationService.workspaceSlugOrNull() } returns null
            coEvery { configurationService.listWorkspaces(any()) } returns
                WorkspaceListResult.Success(
                    listOf(
                        BitbucketWorkspace(slug = "one", uuid = null),
                        BitbucketWorkspace(slug = "two", uuid = null)
                    )
                )
            val viewModel = createViewModel(chooseWorkspace = { _, _ -> null })

            // WHEN
            viewModel.onOAuthLoginClicked()

            // THEN
            assertSoftly {
                viewModel.state.value.oauthMessageIsError shouldBe false
                viewModel.state.value.isBusy shouldBe false
            }
        }

        @Test
        fun `onOAuthLoginClicked unauthorized workspaces - should show the scopes message and not save`() {
            // GIVEN
            every { oauthLoginService.start() } returns CompletableDeferred(OAuthLoginResult.Success(oauthTokens()))
            every { configurationService.workspaceSlugOrNull() } returns null
            coEvery { configurationService.listWorkspaces(any()) } returns WorkspaceListResult.Unauthorized
            val viewModel = createViewModel()

            // WHEN
            viewModel.onOAuthLoginClicked()

            // THEN
            assertSoftly {
                viewModel.state.value.oauthMessageIsError shouldBe true
                viewModel.state.value.isBusy shouldBe false
            }
        }

        @Test
        fun `onOAuthLoginClicked port unavailable - should show an error and clear busy`() {
            // GIVEN
            every { oauthLoginService.start() } returns CompletableDeferred(OAuthLoginResult.PortUnavailable)
            val viewModel = createViewModel()

            // WHEN
            viewModel.onOAuthLoginClicked()

            // THEN
            assertSoftly {
                viewModel.state.value.oauthMessageIsError shouldBe true
                viewModel.state.value.isBusy shouldBe false
            }
        }

        @Test
        fun `external login state change - should mirror progress and notify when it finishes elsewhere`() {
            // GIVEN this view model did not start the login
            var externalChanges = 0
            createViewModel(onExternalAuthChanged = { externalChanges++ })

            // WHEN a login starts and finishes in another project's tab
            loginState.value = OAuthLoginState.InProgress(browserLaunchFailedUrl = null)
            loginState.value = OAuthLoginState.Finished(
                result = OAuthLoginResult.TimedOut,
                finishedAt = Clock.System.now()
            )

            // THEN the external-change callback ran at least once on finish
            (externalChanges >= 1) shouldBe true
        }

        @Test
        fun `onOAuthLoginCancelClicked - should cancel the shared login service`() {
            // GIVEN
            val viewModel = createViewModel()

            // WHEN
            viewModel.onOAuthLoginCancelClicked()

            // THEN
            verify { oauthLoginService.cancel() }
        }
    }
}