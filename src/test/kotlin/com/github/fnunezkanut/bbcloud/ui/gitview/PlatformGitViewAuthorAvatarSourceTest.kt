package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidate
import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidateTier
import com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersCache
import com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersState
import com.github.fnunezkanut.bbcloud.ui.main.AuthorAvatarCache
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PlatformGitViewAuthorAvatarSourceTest {
    private val knownUsersStore = DiffyKnownUsersState.State()
    private val knownUsers = DiffyKnownUsersCache(store = { knownUsersStore })
    private val coroutineScope = CoroutineScope(Dispatchers.Unconfined)

    private fun candidate(accountId: String, displayName: String, avatarUrl: String): MentionCandidate {
        return MentionCandidate(
            uuid = null,
            accountId = accountId,
            displayName = displayName,
            nickname = null,
            avatarUrl = avatarUrl,
            tier = MentionCandidateTier.RecentlySeen
        )
    }

    private fun source(currentUserAvatarUrl: suspend () -> String?): PlatformGitViewAuthorAvatarSource {
        return PlatformGitViewAuthorAvatarSource(
            coroutineScope = coroutineScope,
            currentUserAvatarUrl = currentUserAvatarUrl,
            knownUsers = { knownUsers },
            avatarCache = AuthorAvatarCache()
        )
    }

    @Test
    fun `match - should prefer the signed-in user over a known user with the same name`() {
        runBlocking {
            // GIVEN
            val gitAuthor = GitViewAuthor(name = "Jane Doe", email = "git@example.com")
            knownUsers.record(
                workspace = "acme",
                candidates = listOf(candidate(accountId = "jane", displayName = "Jane Doe", avatarUrl = "avatar-known"))
            )
            val avatarSource = source(currentUserAvatarUrl = { "avatar-current" })

            // WHEN
            val result = avatarSource.match(
                workspace = "acme",
                gitUserEmail = "git@example.com",
                authors = listOf(gitAuthor)
            )

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-current"
        }
    }

    @Test
    fun `match - should prefer a workspace match over all workspaces`() {
        runBlocking {
            // GIVEN
            val gitAuthor = GitViewAuthor(name = "Jane Doe", email = "jane@example.com")
            knownUsers.record(
                workspace = "acme",
                candidates = listOf(candidate(accountId = "ws-jane", displayName = "Jane Doe", avatarUrl = "avatar-workspace"))
            )
            knownUsers.record(
                workspace = "other",
                candidates = listOf(candidate(accountId = "other-jane", displayName = "Jane Doe", avatarUrl = "avatar-other"))
            )
            val avatarSource = source(currentUserAvatarUrl = { null })

            // WHEN
            val result = avatarSource.match(
                workspace = "acme",
                gitUserEmail = null,
                authors = listOf(gitAuthor)
            )

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-workspace"
        }
    }

    @Test
    fun `match - should reuse a non-null current user avatar and retry a null one`() {
        runBlocking {
            // GIVEN
            var loadedAvatarCalls = 0
            val avatarSource = source(
                currentUserAvatarUrl = {
                    loadedAvatarCalls++
                    "avatar-current"
                }
            )
            var nullAvatarCalls = 0
            val nullAvatarSource = source(
                currentUserAvatarUrl = {
                    nullAvatarCalls++
                    null
                }
            )

            // WHEN
            avatarSource.match(workspace = "acme", gitUserEmail = "git@example.com", authors = emptyList())
            avatarSource.match(workspace = "acme", gitUserEmail = "git@example.com", authors = emptyList())
            nullAvatarSource.match(workspace = "acme", gitUserEmail = "git@example.com", authors = emptyList())
            nullAvatarSource.match(workspace = "acme", gitUserEmail = "git@example.com", authors = emptyList())

            // THEN
            assertSoftly {
                loadedAvatarCalls shouldBe 1
                nullAvatarCalls shouldBe 2
            }
        }
    }

    @Test
    fun `match - should keep known user matches when the current user lookup throws`() {
        runBlocking {
            // GIVEN
            val gitAuthor = GitViewAuthor(name = "Jane Doe", email = "jane@example.com")
            knownUsers.record(
                workspace = "acme",
                candidates = listOf(candidate(accountId = "jane", displayName = "Jane Doe", avatarUrl = "avatar-known"))
            )
            val avatarSource = source(currentUserAvatarUrl = { throw IllegalStateException("not signed in") })

            // WHEN
            val result = avatarSource.match(
                workspace = "acme",
                gitUserEmail = null,
                authors = listOf(gitAuthor)
            )

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-known"
        }
    }
}