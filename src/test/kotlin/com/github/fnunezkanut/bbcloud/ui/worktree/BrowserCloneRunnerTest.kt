package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketWorkspaceRepository
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyWorkspaceRepositoryService
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryLookupResult
import com.github.fnunezkanut.bbcloud.config.CheckedOutProjectRegistration
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyProjectCloneService
import com.github.fnunezkanut.bbcloud.git.GitCloneRunner
import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.github.fnunezkanut.bbcloud.project.CheckoutNotice
import com.github.fnunezkanut.bbcloud.project.WatchedProjectMapping
import com.github.fnunezkanut.bbcloud.project.WorkspaceRepositoryCheckout
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class BrowserCloneRunnerTest {
    private val repositoryService = mockk<DiffyWorkspaceRepositoryService>()
    private val configuration = mockk<DiffyConfigurationService>()
    private val openedProject = mockk<Project>(relaxed = true)
    private val notices = mutableListOf<CheckoutNotice>()
    private val published = mutableListOf<String>()
    private val opened = mutableListOf<Path>()
    private val focused = mutableListOf<Project>()
    private var openResult: Project? = openedProject
    private var cloneRuns = 0
    private var cloneGate: CompletableDeferred<Unit>? = null

    private val repository = BitbucketWorkspaceRepository(
        slug = "repo-a",
        name = "Repo A",
        mainBranch = "main",
        httpsCloneUrl = null,
        sshCloneUrl = null,
        avatarUrl = null
    )

    private fun runner(): BrowserCloneRunner {
        val cloneRunner = GitCloneRunner { parent, name, _, _ ->
            cloneRuns++
            cloneGate?.let { gate -> runBlocking { gate.await() } }
            Files.createDirectories(parent.resolve(name).resolve(".git"))
            GitCommandResult(success = true, combinedOutput = "")
        }
        return BrowserCloneRunner(
            checkout = WorkspaceRepositoryCheckout(
                repositoryService = repositoryService,
                cloneService = DiffyProjectCloneService(cloneRunner = cloneRunner, runWithIndicator = { block -> block(null) }),
                configurationService = configuration
            ),
            configuration = { configuration },
            projectOpener = { _, path ->
                opened.add(path)
                openResult
            },
            notifier = { _, notice -> notices.add(notice) },
            publisher = { slug -> published.add(slug) },
            targetProject = { null },
            focusProject = { project -> focused.add(project) }
        )
    }

    private fun configure(projectsDirectory: Path?, existing: String = "", watched: List<WatchedProjectMapping> = emptyList()) {
        every { configuration.projectsDirectoryOrNull() } returns projectsDirectory?.toString()
        every { configuration.localCheckoutPathForRepo(repoSlug = "repo-a") } returns existing
        every { configuration.watchedProjectsForCurrentWorkspace() } returns watched
        coEvery { configuration.registerCheckedOutProject(repoSlug = any(), avatarUrl = any()) } returns CheckedOutProjectRegistration.Watched
    }

    /** Runs one clone on an unconfined scope and waits until it finished. */
    private fun runToCompletion(runner: BrowserCloneRunner) {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.Default + job)
        runner.tryStart(scope = scope, workspace = "acme", repoSlug = "repo-a")
        runBlocking { job.children.forEach { child -> child.join() } }
    }

    @Test
    fun `tryStart - no projects directory should notify an error and not clone`() {
        // GIVEN
        configure(projectsDirectory = null)

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        assertSoftly {
            notices.map { it.type } shouldBe listOf(NotificationType.ERROR)
            cloneRuns shouldBe 0
        }
    }

    @Test
    fun `tryStart - an existing clone should be opened, registered and reported`(
        @TempDir directory: Path
    ) {
        // GIVEN
        val existing = directory.resolve("repo-a").toString()
        configure(projectsDirectory = directory, existing = existing)

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        assertSoftly {
            opened shouldBe listOf(Path.of(existing))
            published shouldBe listOf("repo-a")
            focused shouldBe listOf(openedProject)
            notices.map { it.type } shouldBe listOf(NotificationType.INFORMATION)
            cloneRuns shouldBe 0
        }
    }

    @Test
    fun `tryStart - an existing clone that is listed as unwatched should stay unchanged`(
        @TempDir directory: Path
    ) {
        // GIVEN
        val existing = directory.resolve("repo-a").toString()
        val unwatched = WatchedProjectMapping(localFolderPath = existing, remoteRepoSlug = "repo-a", workspace = "acme", watched = false)
        configure(projectsDirectory = directory, existing = existing, watched = listOf(unwatched))

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        assertSoftly {
            coVerify(exactly = 0) { configuration.registerCheckedOutProject(repoSlug = any(), avatarUrl = any()) }
            published shouldBe emptyList()
            opened shouldBe listOf(Path.of(existing))
        }
    }

    @Test
    fun `tryStart - unauthorized should notify and not clone`(
        @TempDir directory: Path
    ) {
        // GIVEN
        configure(projectsDirectory = directory)
        coEvery { repositoryService.verifyRepository(workspace = "acme", repoSlug = "repo-a") } returns RepositoryLookupResult.Unauthorized

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        assertSoftly {
            notices.map { it.type } shouldBe listOf(NotificationType.ERROR)
            cloneRuns shouldBe 0
        }
    }

    @Test
    fun `tryStart - success should publish, open and report the registration`(
        @TempDir directory: Path
    ) {
        // GIVEN
        configure(projectsDirectory = directory)
        coEvery { repositoryService.verifyRepository(workspace = "acme", repoSlug = "repo-a") } returns RepositoryLookupResult.Found(repository)

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        assertSoftly {
            cloneRuns shouldBe 1
            published shouldBe listOf("repo-a")
            opened shouldBe listOf(directory.resolve("repo-a").toAbsolutePath().normalize())
            notices.map { it.type } shouldBe listOf(NotificationType.INFORMATION)
        }
    }

    @Test
    fun `tryStart - a project that cannot be opened should warn`(
        @TempDir directory: Path
    ) {
        // GIVEN
        configure(projectsDirectory = directory)
        coEvery { repositoryService.verifyRepository(workspace = "acme", repoSlug = "repo-a") } returns RepositoryLookupResult.Found(repository)
        openResult = null

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        assertSoftly {
            cloneRuns shouldBe 1
            notices.map { it.type } shouldBe listOf(NotificationType.WARNING)
        }
    }

    @Test
    fun `tryStart - an unexpected exception should notify a generic error`(
        @TempDir directory: Path
    ) {
        // GIVEN
        configure(projectsDirectory = directory)
        coEvery { repositoryService.verifyRepository(workspace = "acme", repoSlug = "repo-a") } throws IllegalStateException("boom")

        // WHEN
        runToCompletion(runner = runner())

        // THEN
        notices.map { it.type } shouldBe listOf(NotificationType.ERROR)
    }

    @Test
    fun `tryStart - should refuse a second clone of the same repository while one runs`(
        @TempDir directory: Path
    ) {
        // GIVEN
        configure(projectsDirectory = directory)
        coEvery { repositoryService.verifyRepository(workspace = "acme", repoSlug = "repo-a") } returns RepositoryLookupResult.Found(repository)
        val gate = CompletableDeferred<Unit>()
        cloneGate = gate
        val runner = runner()
        val job = SupervisorJob()
        val scope = CoroutineScope(Dispatchers.Default + job)

        // WHEN
        val first = runner.tryStart(scope = scope, workspace = "acme", repoSlug = "repo-a")
        val second = runner.tryStart(scope = scope, workspace = "acme", repoSlug = "repo-a")
        gate.complete(Unit)
        runBlocking { job.children.forEach { child -> child.join() } }
        val third = runner.tryStart(scope = scope, workspace = "acme", repoSlug = "repo-a")
        runBlocking { job.children.forEach { child -> child.join() } }

        // THEN
        assertSoftly {
            first shouldBe true
            second shouldBe false
            third shouldBe true
            notices.map { it.type } shouldContain NotificationType.INFORMATION
        }
    }
}