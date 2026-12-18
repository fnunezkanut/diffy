package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/**
 * The production [WorktreeIncludeCopier]. It wraps the undocumented 2026.3 platform service
 * `GitWorktreeProjectConfigService`, which carries no `ApiStatus` annotation, and isolates it behind
 * [GitWorktreeIncludePlatform] so a platform change affects only the copy. The service runs `git status` through
 * [Project], so a usable project is required even when the source checkout has no open window of its own.
 */
internal class PlatformWorktreeIncludeCopier(
    private val invoke: suspend (Project, VirtualFile, Path) -> List<Path> = { project, sourceRoot, target ->
        PlatformWorktreeIncludeCopier.invokePlatform(project = project, sourceRoot = sourceRoot, worktreePath = target)
    },
    private val resolveRoot: (Path) -> VirtualFile? = { path ->
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
    }
) : WorktreeIncludeCopier {
    override suspend fun copy(project: Project, sourceCheckoutRoot: Path, worktreePath: Path): WorktreeIncludeCopyResult {
        val sourceRoot = resolveRoot(sourceCheckoutRoot)
        if (sourceRoot == null) {
            LOG.debug("Could not resolve the source root for the .worktreeinclude copy")
            return WorktreeIncludeCopyResult.Copied(fileCount = 0)
        }
        return try {
            val copied = invoke(project, sourceRoot, worktreePath)
            WorktreeIncludeCopyResult.Copied(fileCount = copied.size)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: LinkageError) {
            if (LINKAGE_WARNING_LOGGED.compareAndSet(false, true)) {
                LOG.warn("The platform .worktreeinclude copy API is unavailable; skipping the copy", exception)
            } else {
                LOG.debug("The platform .worktreeinclude copy API is unavailable; skipping the copy")
            }
            WorktreeIncludeCopyResult.Unavailable
        } catch (exception: Exception) {
            WorktreeIncludeCopyResult.Failed(cause = exception)
        }
    }

    companion object {
        private val LOG = logger<PlatformWorktreeIncludeCopier>()
        private val LINKAGE_WARNING_LOGGED = AtomicBoolean(false)

        private suspend fun invokePlatform(project: Project, sourceRoot: VirtualFile, worktreePath: Path): List<Path> {
            return suspendCoroutineUninterceptedOrReturn { continuation ->
                GitWorktreeIncludePlatform.copy(project, sourceRoot, worktreePath, continuation)
            }
        }
    }
}