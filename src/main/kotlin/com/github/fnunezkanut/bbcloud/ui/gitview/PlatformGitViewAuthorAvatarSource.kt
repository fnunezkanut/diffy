package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersCache
import com.github.fnunezkanut.bbcloud.ui.main.AuthorAvatarCache
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import javax.swing.Icon

internal class PlatformGitViewAuthorAvatarSource(
    private val coroutineScope: CoroutineScope,
    /** Loads the signed-in Bitbucket user's avatar URL, or null (no login, no organization URL, request failed). */
    private val currentUserAvatarUrl: suspend () -> String?,
    private val knownUsers: () -> DiffyKnownUsersCache = { DiffyKnownUsersCache.getInstance() },
    private val avatarCache: AuthorAvatarCache = AuthorAvatarCache(avatarSize = AVATAR_SIZE_PX)
) : GitViewAuthorAvatarSource {
    @Volatile
    private var cachedCurrentUserAvatarUrl: String? = null

    override suspend fun match(workspace: String?, gitUserEmail: String?, authors: Collection<GitViewAuthor>): Map<GitViewAuthor, GitViewAuthorMatch> {
        val currentAvatarUrl = resolveCurrentUserAvatarUrl()
        val currentUserMatches = matchCurrentUser(
            authors = authors,
            gitUserEmail = gitUserEmail,
            currentUserAvatarUrl = currentAvatarUrl
        )
        val afterCurrentUser = authors.filterNot { author -> author in currentUserMatches }
        val workspaceMatches = matchKnownUsers(
            authors = afterCurrentUser,
            candidates = knownUsers().candidates(workspace = workspace)
        )
        val afterWorkspace = afterCurrentUser.filterNot { author -> author in workspaceMatches }
        val allWorkspaceMatches = if (afterWorkspace.isEmpty()) {
            emptyMap()
        } else {
            matchKnownUsers(authors = afterWorkspace, candidates = knownUsers().candidates(workspace = null))
        }
        val matches = currentUserMatches + workspaceMatches + allWorkspaceMatches
        LOG.debug("Matched ${matches.size} of ${authors.size} Visual Git authors (currentUser=${currentAvatarUrl != null})")
        return matches
    }

    override fun prefetch(urls: Collection<String>, onLoaded: () -> Unit) {
        avatarCache.prefetch(urls = urls, coroutineScope = coroutineScope, onLoaded = onLoaded)
    }

    override fun loadedIconOrNull(url: String): Icon? {
        return avatarCache.cachedIconOrNull(url = url)
    }

    private suspend fun resolveCurrentUserAvatarUrl(): String? {
        cachedCurrentUserAvatarUrl?.let { avatarUrl -> return avatarUrl }
        val avatarUrl = try {
            currentUserAvatarUrl()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Visual Git could not load the signed-in Bitbucket avatar", exception)
            null
        }
        if (avatarUrl != null) {
            cachedCurrentUserAvatarUrl = avatarUrl
        }
        return avatarUrl
    }

    companion object {
        private val LOG = logger<PlatformGitViewAuthorAvatarSource>()
        private const val AVATAR_SIZE_PX = 16
    }
}