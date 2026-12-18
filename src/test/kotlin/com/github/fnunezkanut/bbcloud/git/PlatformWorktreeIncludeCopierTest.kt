package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

@Tag("unit")
class PlatformWorktreeIncludeCopierTest {
    private val project = mockk<Project>()
    private val sourceRoot = mockk<VirtualFile>()
    private val sourcePath = Path.of("/tmp/clone")
    private val worktreePath = Path.of("/tmp/.worktrees/clone--pr-42")

    @Test
    fun `copy - should map a linkage error to Unavailable`() {
        // GIVEN
        val copier = copier(invoke = { _, _, _ -> throw NoSuchMethodError("copyAndCleanUpWorktreeIncludeFiles") })

        // WHEN
        val result = runBlocking { copier.copy(project = project, sourceCheckoutRoot = sourcePath, worktreePath = worktreePath) }

        // THEN
        result shouldBe WorktreeIncludeCopyResult.Unavailable
    }

    @Test
    fun `copy - should map an unexpected exception to Failed`() {
        // GIVEN
        val failure = IllegalStateException("git status failed")
        val copier = copier(invoke = { _, _, _ -> throw failure })

        // WHEN
        val result = runBlocking { copier.copy(project = project, sourceCheckoutRoot = sourcePath, worktreePath = worktreePath) }

        // THEN
        val failed = result.shouldBeInstanceOf<WorktreeIncludeCopyResult.Failed>()
        failed.cause shouldBe failure
    }

    @Test
    fun `copy - should rethrow cancellation`() {
        // GIVEN
        val copier = copier(invoke = { _, _, _ -> throw CancellationException("cancelled") })

        // WHEN / THEN
        shouldThrow<CancellationException> {
            runBlocking { copier.copy(project = project, sourceCheckoutRoot = sourcePath, worktreePath = worktreePath) }
        }
    }

    @Test
    fun `copy - should count the copied paths`() {
        // GIVEN
        val copiedPaths = listOf(Path.of("a"), Path.of("b"), Path.of("c"))
        val copier = copier(invoke = { _, _, _ -> copiedPaths })

        // WHEN
        val result = runBlocking { copier.copy(project = project, sourceCheckoutRoot = sourcePath, worktreePath = worktreePath) }

        // THEN
        result shouldBe WorktreeIncludeCopyResult.Copied(fileCount = 3)
    }

    @Test
    fun `copy - should return zero when the source root cannot be resolved`() {
        // GIVEN
        val copier = PlatformWorktreeIncludeCopier(
            invoke = { _, _, _ -> error("the platform must not be called") },
            resolveRoot = { null }
        )

        // WHEN
        val result = runBlocking { copier.copy(project = project, sourceCheckoutRoot = sourcePath, worktreePath = worktreePath) }

        // THEN
        assertSoftly {
            result shouldBe WorktreeIncludeCopyResult.Copied(fileCount = 0)
        }
    }

    private fun copier(invoke: suspend (Project, VirtualFile, Path) -> List<Path>): PlatformWorktreeIncludeCopier {
        return PlatformWorktreeIncludeCopier(
            invoke = invoke,
            resolveRoot = { sourceRoot }
        )
    }
}