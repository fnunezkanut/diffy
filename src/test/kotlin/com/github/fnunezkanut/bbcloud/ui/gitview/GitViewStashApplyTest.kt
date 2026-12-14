package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotStartWith
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class GitViewStashApplyTest {
    private fun entry(message: String): GitStashEntry {
        return GitStashEntry(selector = "stash@{3}", hash = "abc", time = Instant.fromEpochSeconds(0), message = message)
    }

    @Test
    fun `stashDisplayMessage - should trim the message`() {
        // GIVEN
        val entry = entry(message = " On 1.20.0: test ")

        // WHEN
        val message = stashDisplayMessage(entry = entry)

        // THEN
        message shouldBe "On 1.20.0: test"
    }

    @Test
    fun `stashDisplayMessage - should fall back to the selector for a blank message`() {
        // GIVEN
        val entry = entry(message = "   ")

        // WHEN
        val message = stashDisplayMessage(entry = entry)

        // THEN
        message shouldBe "stash@{3}"
    }

    @Test
    fun `stashOperationWarningKey - should have no warning without an operation and one key per operation`() {
        // WHEN
        val keys = GitOperationState.entries.associateWith { state -> stashOperationWarningKey(state = state) }

        // THEN
        assertSoftly {
            keys.getValue(GitOperationState.NONE).shouldBeNull()
            keys.getValue(GitOperationState.REBASING) shouldBe "gitView.stash.apply.dialog.warning.rebasing"
            keys.getValue(GitOperationState.MERGING) shouldBe "gitView.stash.apply.dialog.warning.merging"
            keys.getValue(GitOperationState.CHERRY_PICKING) shouldBe "gitView.stash.apply.dialog.warning.cherryPicking"
            keys.getValue(GitOperationState.REVERTING) shouldBe "gitView.stash.apply.dialog.warning.reverting"
        }
    }

    @Test
    fun `stashOperationWarningKey - should point at keys that exist in the bundle`() {
        // GIVEN
        val keys = GitOperationState.entries.mapNotNull { state -> stashOperationWarningKey(state = state) }

        // WHEN
        val texts = keys.map { key -> DiffyBundle.message(key) }

        // THEN
        assertSoftly {
            keys.size shouldBe 4
            texts.forEach { text -> text.shouldNotBeNull().shouldNotStartWith("!") }
        }
    }

    @Test
    fun `stash delete - should have its bundle strings`() {
        // GIVEN
        val keys = listOf(
            "gitView.sidebar.stash.apply",
            "gitView.sidebar.stash.delete",
            "gitView.stash.delete.dialog.title",
            "gitView.stash.delete.confirm",
            "gitView.stash.delete.done",
            "gitView.stash.delete.changed"
        )

        // WHEN
        val texts = keys.map { key -> DiffyBundle.message(key) }

        // THEN
        assertSoftly {
            texts.forEach { text -> text.shouldNotBeNull().shouldNotStartWith("!") }
            DiffyBundle.message("gitView.sidebar.stash.apply") shouldBe "Apply Stash"
            DiffyBundle.message("gitView.sidebar.stash.delete") shouldBe "Delete Stash"
        }
    }
}