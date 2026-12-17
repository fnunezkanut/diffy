package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewOpenRequestsTest {
    @Test
    fun `consume - should be false before any request`() {
        // GIVEN
        val requests = GitViewOpenRequests()

        // WHEN / THEN
        requests.consumeCommitView() shouldBe false
        requests.consumePush() shouldBe false
    }

    @Test
    fun `consumeCommitView - should be true once after a request`() {
        // GIVEN
        val requests = GitViewOpenRequests()
        requests.requestCommitView()

        // WHEN / THEN
        requests.consumeCommitView() shouldBe true
        requests.consumeCommitView() shouldBe false
    }

    @Test
    fun `consumePush - should be true once after a request`() {
        // GIVEN
        val requests = GitViewOpenRequests()
        requests.requestPush()

        // WHEN / THEN
        requests.consumePush() shouldBe true
        requests.consumePush() shouldBe false
    }

    @Test
    fun `requests - should be consumed independently`() {
        // GIVEN
        val requests = GitViewOpenRequests()
        requests.requestCommitView()
        requests.requestPush()

        // WHEN
        val push = requests.consumePush()
        val commitView = requests.consumeCommitView()

        // THEN
        push shouldBe true
        commitView shouldBe true
    }
}