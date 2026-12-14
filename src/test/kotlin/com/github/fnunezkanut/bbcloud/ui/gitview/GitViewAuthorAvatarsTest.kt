package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidate
import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidateTier
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewAuthorAvatarsTest {
    private fun author(name: String, email: String): GitViewAuthor {
        return GitViewAuthor(name = name, email = email)
    }

    private fun candidate(displayName: String, nickname: String? = null, avatarUrl: String? = "https://example.com/avatar.png"): MentionCandidate {
        return MentionCandidate(
            uuid = null,
            accountId = displayName,
            displayName = displayName,
            nickname = nickname,
            avatarUrl = avatarUrl,
            tier = MentionCandidateTier.RecentlySeen
        )
    }

    @Nested
    inner class MatchKnownUsers {
        @Test
        fun `display name match - should return its avatar and display name`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jane@example.com")
            val candidates = listOf(candidate(displayName = "Jane Doe", avatarUrl = "avatar-jane"))

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result shouldContainExactly mapOf(
                gitAuthor to GitViewAuthorMatch(avatarUrl = "avatar-jane", displayName = "Jane Doe")
            )
        }

        @Test
        fun `normalized name match - should ignore case extra whitespace and Unicode form`() {
            // GIVEN
            val gitAuthor = author(name = "  NUÑEZ   ", email = "nunez@example.com")
            val candidates = listOf(candidate(displayName = "Nuñez", avatarUrl = "avatar-nunez"))

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-nunez"
        }

        @Test
        fun `nickname match - should equal the author name`() {
            // GIVEN
            val gitAuthor = author(name = "jdoe", email = "jane@example.com")
            val candidates = listOf(candidate(displayName = "Jane Doe", nickname = "jdoe", avatarUrl = "avatar-jane"))

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-jane"
        }

        @Test
        fun `nickname match - should equal the email local part`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jdoe@example.com")
            val candidates = listOf(candidate(displayName = "Jane", nickname = "jdoe", avatarUrl = "avatar-jane"))

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-jane"
        }

        @Test
        fun `tier precedence - should prefer a display name match over a nickname match`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jane@example.com")
            val candidates = listOf(
                candidate(displayName = "Other", nickname = "jane doe", avatarUrl = "avatar-nickname"),
                candidate(displayName = "Jane Doe", avatarUrl = "avatar-display")
            )

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-display"
        }

        @Test
        fun `missing avatar - should be ignored and try the next tier`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jane@example.com")
            val candidates = listOf(
                candidate(displayName = "Jane Doe", nickname = null, avatarUrl = null),
                candidate(displayName = "Other", nickname = "jane doe", avatarUrl = "avatar-nickname")
            )

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-nickname"
        }

        @Test
        fun `ambiguity - should return no match when the same display name has different avatar URLs`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jane@example.com")
            val candidates = listOf(
                candidate(displayName = "Jane Doe", avatarUrl = "avatar-1"),
                candidate(displayName = "Jane Doe", avatarUrl = "avatar-2")
            )

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result.shouldNotContainKey(gitAuthor)
        }

        @Test
        fun `duplicate users - should match when the same display name has the same avatar URL`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jane@example.com")
            val candidates = listOf(
                candidate(displayName = "Jane Doe", avatarUrl = "avatar-1"),
                candidate(displayName = "Jane Doe", avatarUrl = "avatar-1")
            )

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result[gitAuthor]?.avatarUrl shouldBe "avatar-1"
        }

        @Test
        fun `blank identities - should not match`() {
            // GIVEN
            val gitAuthor = author(name = "  ", email = " ")
            val candidates = listOf(candidate(displayName = "Jane Doe", nickname = " "))

            // WHEN
            val result = matchKnownUsers(authors = listOf(gitAuthor), candidates = candidates)

            // THEN
            result.shouldBeEmpty()
        }

        @Test
        fun `matched authors only - should omit authors without a match`() {
            // GIVEN
            val matched = author(name = "Jane Doe", email = "jane@example.com")
            val unmatched = author(name = "John Smith", email = "john@example.com")
            val candidates = listOf(candidate(displayName = "Jane Doe", avatarUrl = "avatar-jane"))

            // WHEN
            val result = matchKnownUsers(authors = listOf(matched, unmatched), candidates = candidates)

            // THEN
            assertSoftly {
                result.keys shouldBe setOf(matched)
                result.shouldNotContainKey(unmatched)
            }
        }
    }

    @Nested
    inner class MatchCurrentUser {
        @Test
        fun `email match - should ignore case and surrounding whitespace`() {
            // GIVEN
            val matching = author(name = "Jane Doe", email = " JANE@example.com ")
            val other = author(name = "John Smith", email = "john@example.com")

            // WHEN
            val result = matchCurrentUser(
                authors = listOf(matching, other),
                gitUserEmail = "jane@example.com",
                currentUserAvatarUrl = "avatar-current"
            )

            // THEN
            result shouldContainExactly mapOf(
                matching to GitViewAuthorMatch(avatarUrl = "avatar-current", displayName = null)
            )
        }

        @Test
        fun `missing values - should return empty for null or blank git email or avatar URL`() {
            // GIVEN
            val gitAuthor = author(name = "Jane Doe", email = "jane@example.com")
            val authors = listOf(gitAuthor)

            // WHEN
            val nullEmail = matchCurrentUser(authors = authors, gitUserEmail = null, currentUserAvatarUrl = "avatar")
            val blankEmail = matchCurrentUser(authors = authors, gitUserEmail = " ", currentUserAvatarUrl = "avatar")
            val nullAvatar = matchCurrentUser(authors = authors, gitUserEmail = "jane@example.com", currentUserAvatarUrl = null)
            val blankAvatar = matchCurrentUser(authors = authors, gitUserEmail = "jane@example.com", currentUserAvatarUrl = " ")

            // THEN
            assertSoftly {
                nullEmail.shouldBeEmpty()
                blankEmail.shouldBeEmpty()
                nullAvatar.shouldBeEmpty()
                blankAvatar.shouldBeEmpty()
            }
        }
    }
}