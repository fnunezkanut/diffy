package com.github.fnunezkanut.bbcloud.git;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import git4idea.workingTrees.GitWorktreeProjectConfigService;
import kotlin.coroutines.Continuation;

import java.nio.file.Path;
import java.util.List;

/**
 * Java bridge to the platform's Kotlin-internal 2026.3 work tree include service. The Kotlin compiler cannot see a
 * service that is internal to the Git plugin module, although the platform exposes it in bytecode. Keeping this
 * bridge tiny and package-private lets {@link PlatformWorktreeIncludeCopier} own all mapping, logging and fallback.
 */
final class GitWorktreeIncludePlatform {
    private GitWorktreeIncludePlatform() {
    }

    static Object copy(
            Project project,
            VirtualFile sourceRoot,
            Path targetWorktreeDir,
            Continuation<? super List<? extends Path>> continuation
    ) {
        GitWorktreeProjectConfigService service = GitWorktreeProjectConfigService.Companion.getInstance(project);
        return service.copyAndCleanUpWorktreeIncludeFiles(sourceRoot, targetWorktreeDir, continuation);
    }
}