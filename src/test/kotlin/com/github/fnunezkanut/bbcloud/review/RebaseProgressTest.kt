package com.github.fnunezkanut.bbcloud.review

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class RebaseProgressTest {
    private fun tips(
        headRevision: String? = "head",
        sourceRemote: String? = "remote-source",
        destinationRemote: String? = "remote-destination"
    ): ObservedBranchTips {
        return ObservedBranchTips(
            headBranch = "feature/foo",
            headRevision = headRevision,
            sourceLocal = "local-source",
            destinationLocal = "local-destination",
            sourceRemote = sourceRemote,
            destinationRemote = destinationRemote
        )
    }

    @Test
    fun `rebaseProgressOf - should prefer rebasing over awaiting push over awaiting Bitbucket`() {
        // GIVEN every combination of the three facts
        val combinations = buildList {
            for (rebasing in listOf(false, true)) {
                for (rebasedLocally in listOf(false, true)) {
                    for (awaitingBitbucket in listOf(false, true)) {
                        add(Triple(rebasing, rebasedLocally, awaitingBitbucket))
                    }
                }
            }
        }

        // WHEN
        val results = combinations.map { (rebasing, rebasedLocally, awaitingBitbucket) ->
            rebaseProgressOf(
                isRebasing = rebasing,
                isRebasedLocally = rebasedLocally,
                isAwaitingBitbucket = awaitingBitbucket
            )
        }

        // THEN
        results shouldBe listOf(
            RebaseProgress.None,
            RebaseProgress.AwaitingBitbucket,
            RebaseProgress.AwaitingPush,
            RebaseProgress.AwaitingPush,
            RebaseProgress.Rebasing,
            RebaseProgress.Rebasing,
            RebaseProgress.Rebasing,
            RebaseProgress.Rebasing
        )
    }

    @Test
    fun `rebaseAncestryOf - should return null when a tip is missing`() {
        // GIVEN
        val noHead = rebaseAncestryOf(
            tips = tips(headRevision = null),
            isAncestor = { _, _ -> false }
        )
        val noSourceRemote = rebaseAncestryOf(
            tips = tips(sourceRemote = null),
            isAncestor = { _, _ -> false }
        )
        val noDestinationRemote = rebaseAncestryOf(
            tips = tips(destinationRemote = null),
            isAncestor = { _, _ -> false }
        )

        // THEN
        noHead.shouldBeNull()
        noSourceRemote.shouldBeNull()
        noDestinationRemote.shouldBeNull()
    }

    @Test
    fun `rebaseAncestryOf - should report rebased locally when HEAD has the destination and the remote source does not`() {
        // GIVEN
        val tips = tips(
            headRevision = "rebased",
            sourceRemote = "old",
            destinationRemote = "main-tip"
        )

        // WHEN
        val result = rebaseAncestryOf(tips = tips) { ancestor, descendant ->
            ancestor == "main-tip" && descendant == "rebased"
        }

        // THEN
        result shouldBe RebaseAncestry(
            headHasDestination = true,
            remoteSourceHasDestination = false
        )
        result?.isRebasedLocally shouldBe true
    }

    @Test
    fun `rebaseAncestryOf - should not report rebased locally when the remote source already has the destination`() {
        // GIVEN the work tree was rebased onto a destination that origin/feature/foo also has, for example after a push
        val tips = tips(
            headRevision = "same",
            sourceRemote = "same",
            destinationRemote = "main-tip"
        )

        // WHEN
        val result = rebaseAncestryOf(tips = tips) { _, _ -> true }

        // THEN
        result shouldBe RebaseAncestry(
            headHasDestination = true,
            remoteSourceHasDestination = true
        )
        result?.isRebasedLocally shouldBe false
    }

    @Test
    fun `rebaseAncestryOf - should not report rebased locally when HEAD lacks the destination`() {
        // GIVEN
        val tips = tips(
            headRevision = "old",
            sourceRemote = "older",
            destinationRemote = "main-tip"
        )

        // WHEN
        val result = rebaseAncestryOf(tips = tips) { _, _ -> false }

        // THEN
        result shouldBe RebaseAncestry(
            headHasDestination = false,
            remoteSourceHasDestination = false
        )
        result?.isRebasedLocally shouldBe false
    }

    @Test
    fun `rebaseAncestryOf - should not call git when the revisions are equal`() {
        // GIVEN
        var calls = 0
        val tips = tips(
            headRevision = "same",
            sourceRemote = "same",
            destinationRemote = "same"
        )

        // WHEN
        val result = rebaseAncestryOf(tips = tips) { _, _ ->
            calls++
            false
        }

        // THEN
        calls shouldBe 0
        result shouldBe RebaseAncestry(
            headHasDestination = true,
            remoteSourceHasDestination = true
        )
    }

    @Test
    fun `rebaseAncestryOf - should call git once when HEAD equals the remote source`() {
        // GIVEN
        var calls = 0
        val tips = tips(
            headRevision = "rebased",
            sourceRemote = "rebased",
            destinationRemote = "main-tip"
        )

        // WHEN
        val result = rebaseAncestryOf(tips = tips) { _, _ ->
            calls++
            true
        }

        // THEN
        calls shouldBe 1
        result shouldBe RebaseAncestry(
            headHasDestination = true,
            remoteSourceHasDestination = true
        )
    }
}