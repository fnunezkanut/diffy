package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocator
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ProjectCloser
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.intellij.openapi.project.Project
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class PlatformGitViewWorktreeAttacherTest {
    private val source = Path.of("/tmp/repo")
    private val target = Path.of("/tmp/worktrees/repo--feat")
    private val workTreeDirectory = Path.of("/tmp/worktrees")
    private val events = mutableListOf<String>()
    private val worktreeService = mockk<DiffyWorktreeService>()
    private val worktreeOpener = mockk<PullRequestWorktreeOpener>()
    private val project = mockk<Project>(relaxed = true)

    private fun attacher(openProject: Project? = project, closeResult: Boolean = true, tryBeginOpen: Boolean = true): PlatformGitViewWorktreeAttacher {
        every { worktreeOpener.tryBeginOpen(any()) } answers {
            events += "begin"
            tryBeginOpen
        }
        every { worktreeOpener.endOpen(any()) } answers {
            events += "end"
        }
        coEvery { worktreeService.removeBranchWorktree(any(), any(), any()) } answers {
            events += "remove"
            WorktreeRemovalResult.Success
        }
        return PlatformGitViewWorktreeAttacher(
            configurationService = { mockk<DiffyConfigurationService>() },
            worktreeService = { worktreeService },
            worktreeOpener = { worktreeOpener },
            openProjectLocator = OpenProjectLocator { openProject },
            projectCloser = ProjectCloser { project ->
                events += "close"
                closeResult
            }
        )
    }

    @Test
    fun `removeBranchWorktree - should close the open window before removing and always release the guard`() {
        // GIVEN
        val attacher = attacher()

        // WHEN
        val result = runBlocking {
            attacher.removeBranchWorktree(
                sourceCheckoutRoot = source,
                worktreePath = target,
                workTreeDirectory = workTreeDirectory,
                closeWindow = true
            )
        }

        // THEN
        result shouldBe WorktreeRemovalResult.Success
        events shouldContainExactly listOf("begin", "close", "remove", "end")
    }

    @Test
    fun `removeBranchWorktree - should remove without closing when no window is open`() {
        // GIVEN
        val attacher = attacher(openProject = null)

        // WHEN
        val result = runBlocking {
            attacher.removeBranchWorktree(
                sourceCheckoutRoot = source,
                worktreePath = target,
                workTreeDirectory = workTreeDirectory,
                closeWindow = false
            )
        }

        // THEN
        result shouldBe WorktreeRemovalResult.Success
        events shouldContainExactly listOf("begin", "remove", "end")
    }

    @Test
    fun `removeBranchWorktree - should not remove when the window cannot be closed`() {
        // GIVEN
        val attacher = attacher(closeResult = false)

        // WHEN
        val result = runBlocking {
            attacher.removeBranchWorktree(
                sourceCheckoutRoot = source,
                worktreePath = target,
                workTreeDirectory = workTreeDirectory,
                closeWindow = true
            )
        }

        // THEN
        result shouldBe WorktreeRemovalResult.Failed(output = WORKTREE_WINDOW_CLOSE_FAILED)
        events shouldContainExactly listOf("begin", "close", "end")
        coVerify(exactly = 0) { worktreeService.removeBranchWorktree(any(), any(), any()) }
    }

    @Test
    fun `removeBranchWorktree - should not touch anything while the work tree is being opened`() {
        // GIVEN
        val attacher = attacher(tryBeginOpen = false)

        // WHEN
        val result = runBlocking {
            attacher.removeBranchWorktree(
                sourceCheckoutRoot = source,
                worktreePath = target,
                workTreeDirectory = workTreeDirectory,
                closeWindow = false
            )
        }

        // THEN
        result shouldBe WorktreeRemovalResult.Failed(output = "work tree is already being opened")
        events shouldContainExactly listOf("begin")
        coVerify(exactly = 0) { worktreeService.removeBranchWorktree(any(), any(), any()) }
    }
}