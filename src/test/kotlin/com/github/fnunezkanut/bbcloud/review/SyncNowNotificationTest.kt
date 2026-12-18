package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.git.SyncNowBlockReason
import com.github.fnunezkanut.bbcloud.git.SyncNowOutcome
import com.intellij.notification.NotificationType
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class SyncNowNotificationTest {
    private val state = BehindDestinationBarUiState(
        pullRequestId = 42L,
        message = "This pull request is 2 commits behind \"main\".",
        tooltip = "tooltip",
        sourceBranch = "feature/foo",
        destinationBranch = "main"
    )

    @Test
    fun `syncNowNotificationOf - should show an information balloon after a push`() {
        // GIVEN
        val outcome = SyncNowOutcome.Pushed(headRevision = "headhash")

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome)

        // THEN
        notification.shouldNotBeNull()
        assertSoftly {
            notification.title shouldBe "Synced \"main\" into \"feature/foo\""
            notification.content shouldBe null
            notification.type shouldBe NotificationType.INFORMATION
        }
    }

    @Test
    fun `syncNowNotificationOf - should show an information balloon when already up to date`() {
        // GIVEN
        val outcome = SyncNowOutcome.AlreadyUpToDate

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome)

        // THEN
        notification.shouldNotBeNull()
        assertSoftly {
            notification.title shouldBe "The branch already has the latest \"main\" commits."
            notification.type shouldBe NotificationType.INFORMATION
        }
    }

    @Test
    fun `syncNowNotificationOf - should warn with a reason when the sync did not start`() {
        // GIVEN
        val reasons = SyncNowBlockReason.entries

        // WHEN
        val notifications = reasons.map { reason ->
            reason to syncNowNotificationOf(
                state = state,
                outcome = SyncNowOutcome.NotReady(reason = reason)
            ).shouldNotBeNull()
        }

        // THEN
        notifications.forEach { (_, notification) ->
            assertSoftly {
                notification.title shouldBe "Sync now did not run"
                notification.content.shouldNotBeNull()
                notification.type shouldBe NotificationType.WARNING
            }
        }
    }

    @Test
    fun `syncNowNotificationOf - should warn with the fetch failure`() {
        // GIVEN
        val outcome = SyncNowOutcome.FetchFailed

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome).shouldNotBeNull()

        // THEN
        assertSoftly {
            notification.type shouldBe NotificationType.WARNING
            notification.content.shouldNotBeNull()
            notification.content!! shouldContain "main"
            notification.content!! shouldContain "feature/foo"
        }
    }

    @Test
    fun `syncNowNotificationOf - should suggest the AI rebase when the destination conflicts`() {
        // GIVEN
        val outcome = SyncNowOutcome.Conflicts

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome).shouldNotBeNull()

        // THEN
        assertSoftly {
            notification.type shouldBe NotificationType.WARNING
            notification.content.shouldNotBeNull()
            notification.content!! shouldContain "Rebase onto latest with AI"
        }
    }

    @Test
    fun `syncNowNotificationOf - should warn when the merge check could not run`() {
        // GIVEN
        val outcome = SyncNowOutcome.CheckFailed

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome).shouldNotBeNull()

        // THEN
        assertSoftly {
            notification.type shouldBe NotificationType.WARNING
            notification.content.shouldNotBeNull()
            notification.content!! shouldContain "2.38"
        }
    }

    @Test
    fun `syncNowNotificationOf - should report an aborted merge`() {
        // GIVEN
        val outcome = SyncNowOutcome.MergeFailed(gitMessage = "CONFLICT (content): file.txt", aborted = true)

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome).shouldNotBeNull()

        // THEN
        assertSoftly {
            notification.title shouldBe "Sync now: merge failed"
            notification.content.shouldNotBeNull()
            notification.content!! shouldContain "merge was aborted"
            notification.content!! shouldContain "CONFLICT (content): file.txt"
            notification.type shouldBe NotificationType.ERROR
        }
    }

    @Test
    fun `syncNowNotificationOf - should report a failed push with the merge kept locally`() {
        // GIVEN
        val outcome = SyncNowOutcome.PushFailed(gitMessage = "remote: push rejected")

        // WHEN
        val notification = syncNowNotificationOf(state = state, outcome = outcome).shouldNotBeNull()

        // THEN
        assertSoftly {
            notification.title shouldBe "Sync now: push failed"
            notification.content.shouldNotBeNull()
            notification.content!! shouldContain "remote: push rejected"
            notification.content!! shouldContain "local branch"
            notification.type shouldBe NotificationType.ERROR
        }
    }

    @Test
    fun `redactUrlCredentials - should remove user and token from https urls`() {
        // GIVEN
        val text = "fatal: unable to access " +
            "'https://x-token-auth:abc123@bitbucket.org/acme-workspace/my-repo.git/': The requested URL returned error: 403"

        // WHEN
        val redacted = redactUrlCredentials(text = text)

        // THEN
        assertSoftly {
            redacted shouldContain "https://***@bitbucket.org/acme-workspace/my-repo.git/"
            redacted shouldNotContain "abc123"
            redacted shouldNotContain "x-token-auth"
        }
    }

    @Test
    fun `redactUrlCredentials - should keep a url without credentials unchanged`() {
        // GIVEN
        val text = "ssh://git@bitbucket.org/acme-workspace/my-repo.git"

        // WHEN
        val redacted = redactUrlCredentials(text = text)

        // THEN
        redacted shouldBe "ssh://***@bitbucket.org/acme-workspace/my-repo.git"
    }
}