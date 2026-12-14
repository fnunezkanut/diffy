package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketWorkspaceRepository
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyWorkspaceRepositoryService
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryLookupResult
import com.github.fnunezkanut.bbcloud.config.CheckedOutProjectRegistration
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyProjectCloneService
import com.github.fnunezkanut.bbcloud.git.GitCloneRunner
import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.intellij.notification.NotificationType
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class WorkspaceRepositoryCheckoutTest {
    private val repositoryService = mockk<DiffyWorkspaceRepositoryService>()
    private val configurationService = mockk<DiffyConfigurationService>()
    private val cloneUrls = mutableListOf<String>()

    private fun repository(sshCloneUrl: String?): BitbucketWorkspaceRepository {
        return BitbucketWorkspaceRepository(
            slug = "repo-a",
            name = "Repo A",
            mainBranch = "main",
            httpsCloneUrl = null,
            sshCloneUrl = sshCloneUrl,
            avatarUrl = "https://example.com/avatar.png"
        )
    }

    private fun checkout(runner: GitCloneRunner): WorkspaceRepositoryCheckout {
        return WorkspaceRepositoryCheckout(
            repositoryService = repositoryService,
            cloneService = DiffyProjectCloneService(cloneRunner = runner, runWithIndicator = { block -> block(null) }),
            configurationService = configurationService
        )
    }

    private fun succeedingRunner(): GitCloneRunner {
        return GitCloneRunner { parent, name, url, _ ->
            cloneUrls.add(url)
            Files.createDirectories(parent.resolve(name).resolve(".git"))
            GitCommandResult(success = true, combinedOutput = "")
        }
    }

    private suspend fun run(checkout: WorkspaceRepositoryCheckout, directory: Path, verified: BitbucketWorkspaceRepository): WorkspaceRepositoryCheckoutResult {
        return checkout.cloneAndRegister(
            workspace = "acme",
            projectsDirectory = directory,
            verified = verified,
            runClone = { cloneStep -> cloneStep() }
        )
    }

    @Nested
    inner class CloneAndRegister {
        @Test
        fun `cloneAndRegister - success should register the project and return CheckedOut`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                coEvery { configurationService.registerCheckedOutProject(repoSlug = "repo-a", avatarUrl = "https://example.com/avatar.png") } returns
                    CheckedOutProjectRegistration.Watched
                val verified = repository(sshCloneUrl = "git@bitbucket.org:acme/repo-a.git")

                // WHEN
                val result = run(checkout = checkout(runner = succeedingRunner()), directory = directory, verified = verified)

                // THEN
                assertSoftly {
                    val checkedOut = result.shouldBeInstanceOf<WorkspaceRepositoryCheckoutResult.CheckedOut>()
                    checkedOut.registration shouldBe CheckedOutProjectRegistration.Watched
                    checkedOut.checkoutPath shouldBe directory.resolve("repo-a").toAbsolutePath().normalize()
                    coVerify(exactly = 1) { configurationService.registerCheckedOutProject(repoSlug = "repo-a", avatarUrl = any()) }
                }
            }

        @Test
        fun `cloneAndRegister - an existing folder should return AlreadyPresent and not register`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                Files.createDirectory(directory.resolve("repo-a"))

                // WHEN
                val result = run(checkout = checkout(runner = succeedingRunner()), directory = directory, verified = repository(sshCloneUrl = null))

                // THEN
                assertSoftly {
                    result.shouldBeInstanceOf<WorkspaceRepositoryCheckoutResult.AlreadyPresent>()
                    coVerify(exactly = 0) { configurationService.registerCheckedOutProject(repoSlug = any(), avatarUrl = any()) }
                }
            }

        @Test
        fun `cloneAndRegister - a failed clone should return CloneFailed with the output`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val runner = GitCloneRunner { _, _, _, _ -> GitCommandResult(success = false, combinedOutput = "Permission denied (publickey)") }

                // WHEN
                val result = run(checkout = checkout(runner = runner), directory = directory, verified = repository(sshCloneUrl = null))

                // THEN
                result shouldBe WorkspaceRepositoryCheckoutResult.CloneFailed(output = "Permission denied (publickey)")
            }

        @Test
        fun `cloneAndRegister - an invalid slug should return InvalidTarget`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val verified = repository(sshCloneUrl = null).copy(slug = "../x")

                // WHEN
                val result = run(checkout = checkout(runner = succeedingRunner()), directory = directory, verified = verified)

                // THEN
                result shouldBe WorkspaceRepositoryCheckoutResult.InvalidTarget
            }

        @Test
        fun `cloneAndRegister - should use the fallback SSH URL when Bitbucket gives no usable SSH link`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                coEvery { configurationService.registerCheckedOutProject(repoSlug = any(), avatarUrl = any()) } returns
                    CheckedOutProjectRegistration.Watched
                val verified = repository(sshCloneUrl = "https://bitbucket.org/acme/repo-a.git")

                // WHEN
                run(checkout = checkout(runner = succeedingRunner()), directory = directory, verified = verified)

                // THEN
                cloneUrls shouldBe listOf("git@ssh.bitbucket.org:acme/repo-a")
            }
    }

    @Test
    fun `verify - should delegate to the repository service`(): Unit =
        runBlocking {
            // GIVEN
            coEvery { repositoryService.verifyRepository(workspace = "acme", repoSlug = "repo-a") } returns RepositoryLookupResult.NotFound

            // WHEN
            val result = checkout(runner = succeedingRunner()).verify(workspace = "acme", repoSlug = "repo-a")

            // THEN
            result shouldBe RepositoryLookupResult.NotFound
        }

    @Nested
    inner class FailureText {
        @Test
        fun `checkoutFailureText - should use the generic text for blank output`() {
            checkoutFailureText(output = "  \n ", genericText = { "generic" }) shouldBe "generic"
        }

        @Test
        fun `checkoutFailureText - should cut long output to 600 characters and an ellipsis`() {
            // GIVEN
            val output = "x".repeat(700)

            // WHEN
            val text = checkoutFailureText(output = output, genericText = { "generic" })

            // THEN
            text shouldBe "x".repeat(600) + "\u2026"
        }

        @Test
        fun `checkoutFailureText - should keep short output trimmed`() {
            checkoutFailureText(output = " boom \n", genericText = { "generic" }) shouldBe "boom"
        }
    }

    @Nested
    inner class RegistrationNotices {
        private val lookup: (String, List<Any>) -> String = { key, arguments -> "$key $arguments" }

        @Test
        fun `registrationNotice - Watched should be information with the branch`() {
            // WHEN
            val notice = registrationNotice(
                slug = "repo-a",
                branch = "dev",
                mainBranch = "main",
                registration = CheckedOutProjectRegistration.Watched,
                message = lookup
            )

            // THEN
            notice shouldBe CheckoutNotice(
                content = "workspace.watchedProjects.checkout.done [repo-a, dev]",
                type = NotificationType.INFORMATION
            )
        }

        @Test
        fun `registrationNotice - Watched should fall back to the main branch`() {
            val notice = registrationNotice(
                slug = "repo-a",
                branch = null,
                mainBranch = "main",
                registration = CheckedOutProjectRegistration.Watched,
                message = lookup
            )

            notice.content shouldBe "workspace.watchedProjects.checkout.done [repo-a, main]"
        }

        @Test
        fun `registrationNotice - the limit should warn with the maximum`() {
            val notice = registrationNotice(
                slug = "repo-a",
                branch = null,
                mainBranch = null,
                registration = CheckedOutProjectRegistration.AddedUnwatchedLimitReached,
                message = lookup
            )

            assertSoftly {
                notice.content shouldBe "workspace.watchedProjects.checkout.doneLimit [repo-a, 20]"
                notice.type shouldBe NotificationType.WARNING
            }
        }

        @Test
        fun `registrationNotice - not resolvable and not configured should warn that it is not watched`() {
            val resolvable = registrationNotice(
                slug = "repo-a",
                branch = null,
                mainBranch = null,
                registration = CheckedOutProjectRegistration.NotResolvable,
                message = lookup
            )
            val configured = registrationNotice(
                slug = "repo-a",
                branch = null,
                mainBranch = null,
                registration = CheckedOutProjectRegistration.NotConfigured,
                message = lookup
            )

            assertSoftly {
                resolvable shouldBe configured
                resolvable.content shouldBe "workspace.watchedProjects.checkout.doneNotWatched [repo-a]"
                resolvable.type shouldBe NotificationType.WARNING
            }
        }
    }
}