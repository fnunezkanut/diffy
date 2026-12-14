package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyWorkspaceRepositoryService
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketRepositoryClient
import com.github.fnunezkanut.bbcloud.cache.DiffyWorkspaceRepositoryCache
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyProjectCloneService
import com.github.fnunezkanut.bbcloud.project.WorkspaceRepositoryCheckout
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import kotlinx.coroutines.CoroutineScope

/**
 * Clones a repository for a browser "Clone in IntelliJ" request (`/api/diffy/clone`). The REST service only validates
 * and calls [tryStartClone]; the work runs on this service's scope in [BrowserCloneRunner] and every outcome becomes an
 * IDE notification.
 */
@Service(Service.Level.APP)
class BrowserRepositoryCloner(private val coroutineScope: CoroutineScope) {
    private val runner: BrowserCloneRunner by lazy {
        val repositoryService = DiffyWorkspaceRepositoryService(
            accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>(),
            repositoryListClient = OkHttpBitbucketRepositoryClient(),
            repositoryCache = DiffyWorkspaceRepositoryCache.getInstance()
        )
        BrowserCloneRunner.createDefault(
            checkout = WorkspaceRepositoryCheckout(
                repositoryService = repositoryService,
                cloneService = DiffyProjectCloneService(),
                configurationService = DiffyConfigurationService.getInstance()
            )
        )
    }

    /** Returns false when a clone of the same repository is already running; otherwise starts one and returns true. */
    fun tryStartClone(workspace: String, repoSlug: String): Boolean {
        return runner.tryStart(scope = coroutineScope, workspace = workspace, repoSlug = repoSlug)
    }

    companion object {
        fun getInstance(): BrowserRepositoryCloner {
            return ApplicationManager.getApplication().service()
        }
    }
}