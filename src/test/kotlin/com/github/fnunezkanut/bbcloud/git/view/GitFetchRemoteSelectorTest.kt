package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitFetchRemoteSelectorTest {
    @Test
    fun `select - should return null when no usable remote exists`() {
        // WHEN / THEN
        assertSoftly {
            GitFetchRemoteSelector.select(remoteNames = emptyList()) shouldBe null
            GitFetchRemoteSelector.select(remoteNames = listOf("", "  ")) shouldBe null
        }
    }

    @Test
    fun `select - should prefer origin and preserve the configured order otherwise`() {
        // WHEN / THEN
        assertSoftly {
            GitFetchRemoteSelector.select(remoteNames = listOf("upstream", "origin")) shouldBe "origin"
            GitFetchRemoteSelector.select(remoteNames = listOf("upstream", "fork")) shouldBe "upstream"
        }
    }

    @Test
    fun `isSafeArgument - should reject blank and option-like names`() {
        // WHEN / THEN
        assertSoftly {
            GitFetchRemoteSelector.isSafeArgument(remoteName = "origin") shouldBe true
            GitFetchRemoteSelector.isSafeArgument(remoteName = "a/b") shouldBe true
            GitFetchRemoteSelector.isSafeArgument(remoteName = "") shouldBe false
            GitFetchRemoteSelector.isSafeArgument(remoteName = " ") shouldBe false
            GitFetchRemoteSelector.isSafeArgument(remoteName = "--upload-pack=evil") shouldBe false
        }
    }
}