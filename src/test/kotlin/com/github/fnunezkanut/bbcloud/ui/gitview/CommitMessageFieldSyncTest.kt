package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CommitMessageFieldSyncTest {
    @Nested
    inner class FromField {
        @Test
        fun `fromField - should return only text that differs from the current value`() {
            // GIVEN a sync that starts on the view model's current text
            val sync = CommitMessageFieldSync(initial = "")

            // WHEN the field reports its initial text, then a new one
            val unchanged = sync.fromField(text = "")
            val typed = sync.fromField(text = "a")

            // THEN only the new text goes to the view model
            assertSoftly {
                unchanged shouldBe null
                typed shouldBe "a"
            }
        }

        @Test
        fun `fromField - should ignore a repeated identical text`() {
            // GIVEN a sync that already sent "a"
            val sync = CommitMessageFieldSync(initial = "")
            sync.fromField(text = "a")

            // WHEN the field reports "a" again
            val repeated = sync.fromField(text = "a")

            // THEN nothing is sent to the view model
            repeated shouldBe null
        }

        @Test
        fun `fromField - should ignore a text the sync already took from the view model`() {
            // GIVEN a sync that applied the amend prefill
            val sync = CommitMessageFieldSync(initial = "")
            val prefill = sync.fromState(message = "previous message")

            // WHEN the field reports the text it was just given
            val echoed = sync.fromField(text = "previous message")

            // THEN nothing is sent back to the view model
            assertSoftly {
                prefill shouldBe "previous message"
                echoed shouldBe null
            }
        }
    }

    @Nested
    inner class FromState {
        @Test
        fun `fromState - should ignore the echo of a text the field sent`() {
            // GIVEN a sync that sent "a"
            val sync = CommitMessageFieldSync(initial = "")
            sync.fromField(text = "a")

            // WHEN the view model echoes "a"
            val incoming = sync.fromState(message = "a")

            // THEN the field is left alone
            incoming shouldBe null
        }

        @Test
        fun `fromState - should ignore a stale echo that arrives after newer text`() {
            // GIVEN a field that sent "a" and then "ab"
            val sync = CommitMessageFieldSync(initial = "")
            sync.fromField(text = "a")
            sync.fromField(text = "ab")

            // WHEN the view model echoes the stale "a" first, then "ab"
            val stale = sync.fromState(message = "a")
            val latest = sync.fromState(message = "ab")

            // THEN neither resets the field, and a later clear from the view model is still applied
            assertSoftly {
                stale shouldBe null
                latest shouldBe null
                sync.fromState(message = "") shouldBe ""
            }
        }

        @Test
        fun `fromState - should acknowledge every pending text up to the latest matching echo`() {
            // GIVEN a field that typed, deleted everything, and typed again before the view model caught up
            val sync = CommitMessageFieldSync(initial = "")
            sync.fromField(text = "a")
            sync.fromField(text = "")
            sync.fromField(text = "a")

            // WHEN the view model echoes "a"
            val echo = sync.fromState(message = "a")

            // THEN the echo clears the whole queue, so a later real clear is not mistaken for an echo
            assertSoftly {
                echo shouldBe null
                sync.fromState(message = "") shouldBe ""
            }
        }

        @Test
        fun `fromState - should apply a clear after commit once`() {
            // GIVEN a field whose message was committed
            val sync = CommitMessageFieldSync(initial = "")
            sync.fromField(text = "msg")
            val echo = sync.fromState(message = "msg")

            // WHEN the view model clears the message, and the field reports the empty text
            val cleared = sync.fromState(message = "")
            val reported = sync.fromField(text = "")

            // THEN the clear reaches the field without being sent back to the view model
            assertSoftly {
                echo shouldBe null
                cleared shouldBe ""
                reported shouldBe null
            }
        }

        @Test
        fun `fromState - should apply the amend prefill once`() {
            // GIVEN an empty field
            val sync = CommitMessageFieldSync(initial = "")

            // WHEN the view model prefills the amended message
            val prefill = sync.fromState(message = "previous message")
            val echoed = sync.fromState(message = "previous message")

            // THEN the field receives it once, not again on a repeated state
            assertSoftly {
                prefill shouldBe "previous message"
                echoed shouldBe null
            }
        }

        @Test
        fun `fromState - should ignore the initial value`() {
            // GIVEN a sync seeded with a draft the field already shows
            val sync = CommitMessageFieldSync(initial = "draft")

            // WHEN the view model reports the same draft
            val incoming = sync.fromState(message = "draft")

            // THEN the field is left alone
            incoming shouldBe null
        }
    }
}