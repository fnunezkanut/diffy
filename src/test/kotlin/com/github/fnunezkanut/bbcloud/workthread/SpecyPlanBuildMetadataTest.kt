package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class SpecyPlanBuildMetadataTest {
    private val started = "2026-12-28 10:11:05"
    private val ended = "2026-12-28 10:42:17"

    @Nested
    inner class FormatDateTime {
        @Test
        fun `format - should write the local date and time with seconds`() {
            // GIVEN
            val instant = Instant.parse("2026-12-28T09:11:05Z")

            // WHEN
            val result = SpecyPlanBuildMetadata.formatDateTime(instant = instant, timeZone = TimeZone.UTC)

            // THEN
            result shouldBe "2026-12-28 09:11:05"
        }

        @Test
        fun `format - should pad single-digit date and time fields`() {
            // GIVEN
            val instant = Instant.parse("2026-01-02T03:04:05Z")

            // WHEN
            val result = SpecyPlanBuildMetadata.formatDateTime(instant = instant, timeZone = TimeZone.UTC)

            // THEN
            result shouldBe "2026-01-02 03:04:05"
        }
    }

    @Nested
    inner class WithStarted {
        @Test
        fun `withStarted - should append the Metadata section at the very end`() {
            // GIVEN
            val content = "# Plan\n\n- [ ] Do it\n\n<!-- diffy:slug=DoIt -->\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = started)

            // THEN
            result shouldBe "# Plan\n\n- [ ] Do it\n\n<!-- diffy:slug=DoIt -->\n\n"
                .plus("## Metadata\n\nBuild based on this plan started at $started\n")
        }

        @Test
        fun `withStarted - should normalize CRLF line endings`() {
            // GIVEN
            val content = "# Plan\r\n\r\nText\r\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = started)

            // THEN
            result shouldBe "# Plan\n\nText\n\n## Metadata\n\nBuild based on this plan started at $started\n"
        }

        @Test
        fun `withStarted - should append a second build on separate lines`() {
            // GIVEN
            val first = SpecyPlanBuildMetadata.withStarted(content = "# Plan\n", dateTime = started)

            // WHEN
            val result = SpecyPlanBuildMetadata.withStarted(content = first, dateTime = "2026-12-28 11:00:00")

            // THEN
            result shouldEndWith "## Metadata\n\nBuild based on this plan started at $started\n\n" +
                "Build based on this plan started at 2026-12-28 11:00:00\n"
        }

        @Test
        fun `withStarted - should move a Metadata section in the middle to the end`() {
            // GIVEN
            val content = "# Plan\n\n## Metadata\n\nBuild based on this plan started at $started\n\n" +
                "## Notes\n\nKeep these notes.\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = "2026-12-28 11:00:00")

            // THEN
            result shouldBe "# Plan\n\n## Notes\n\nKeep these notes.\n\n## Metadata\n\n" +
                "Build based on this plan started at $started\n\n" +
                "Build based on this plan started at 2026-12-28 11:00:00\n"
        }

        @Test
        fun `withStarted - should ignore a Metadata heading inside a fenced code block`() {
            // GIVEN
            val content = "# Plan\n\n```markdown\n## Metadata\nBuild based on this plan started at earlier\n```\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = started)

            // THEN
            assertSoftly {
                result shouldContain "```markdown\n## Metadata\nBuild based on this plan started at earlier\n```"
                result shouldEndWith "## Metadata\n\nBuild based on this plan started at $started\n"
            }
        }

        @Test
        fun `withStarted - should keep user lines of the section`() {
            // GIVEN
            val content = "# Plan\n\n## Metadata\n\nCreated by Diffy\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = started)

            // THEN
            result shouldEndWith "## Metadata\n\nCreated by Diffy\n\nBuild based on this plan started at $started\n"
        }
    }

    @Nested
    inner class WithEnded {
        @Test
        fun `withEnded - should append the ended line after the started line`() {
            // GIVEN
            val content = SpecyPlanBuildMetadata.withStarted(content = "# Plan\n", dateTime = started)

            // WHEN
            val result = SpecyPlanBuildMetadata.withEnded(content = content, dateTime = ended, startedAt = started)

            // THEN
            result shouldEndWith "## Metadata\n\nBuild based on this plan started at $started\n\n" +
                "Build based on this plan ended at $ended\n"
        }

        @Test
        fun `withEnded - should write the start back when the section has no open start`() {
            // GIVEN
            val content = "# Plan\n\n## Metadata\n\nNotes\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withEnded(content = content, dateTime = ended, startedAt = started)

            // THEN
            result shouldEndWith "## Metadata\n\nNotes\n\nBuild based on this plan started at $started\n\n" +
                "Build based on this plan ended at $ended\n"
        }

        @Test
        fun `withEnded - should keep user lines in the section`() {
            // GIVEN
            val content = "# Plan\n\n## Metadata\n\nBuild based on this plan started at $started\n\nKeep this note\n"

            // WHEN
            val result = SpecyPlanBuildMetadata.withEnded(content = content, dateTime = ended, startedAt = null)

            // THEN
            result shouldEndWith "## Metadata\n\nBuild based on this plan started at $started\n\nKeep this note\n\n" +
                "Build based on this plan ended at $ended\n"
        }
    }

    @Nested
    inner class StateOf {
        @Test
        fun `stateOf - should return the empty state without a Metadata section`() {
            // WHEN
            val state = SpecyPlanBuildMetadata.stateOf(content = "# Plan\n\nNo build yet\n")

            // THEN
            state shouldBe SpecyPlanBuildState(lastStartedAt = null, lastEndedAt = null, isStartOpen = false)
        }

        @Test
        fun `stateOf - should see an open started line`() {
            // WHEN
            val state = SpecyPlanBuildMetadata.stateOf(
                content = "## Metadata\n\nBuild based on this plan started at $started\n"
            )

            // THEN
            state shouldBe SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = null, isStartOpen = true)
        }

        @Test
        fun `stateOf - should see the end of a build`() {
            // WHEN
            val state = SpecyPlanBuildMetadata.stateOf(
                content = "## Metadata\n\nBuild based on this plan started at $started\n\n" +
                    "Build based on this plan ended at $ended\n"
            )

            // THEN
            state shouldBe SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = ended, isStartOpen = false)
        }

        @Test
        fun `stateOf - should keep the last end when a new build started`() {
            // WHEN
            val state = SpecyPlanBuildMetadata.stateOf(
                content = "## Metadata\n\nBuild based on this plan started at 2026-12-28 09:00:00\n\n" +
                    "Build based on this plan ended at 2026-12-28 09:30:00\n\n" +
                    "Build based on this plan started at $started\n"
            )

            // THEN
            state shouldBe SpecyPlanBuildState(
                lastStartedAt = started,
                lastEndedAt = "2026-12-28 09:30:00",
                isStartOpen = true
            )
        }

        @Test
        fun `stateOf - should read bullet-prefixed build lines`() {
            // WHEN
            val state = SpecyPlanBuildMetadata.stateOf(
                content = "## Metadata\n\n- Build based on this plan started at $started\n" +
                    "* Build based on this plan ended at $ended\n"
            )

            // THEN
            state shouldBe SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = ended, isStartOpen = false)
        }

        @Test
        fun `stateOf - should ignore a build line with an empty date`() {
            // WHEN
            val state = SpecyPlanBuildMetadata.stateOf(
                content = "## Metadata\n\nBuild based on this plan started at \n\n" +
                    "Build based on this plan ended at $ended\n"
            )

            // THEN
            state shouldBe SpecyPlanBuildState(lastStartedAt = null, lastEndedAt = ended, isStartOpen = false)
        }
    }

    @Nested
    inner class BannerOf {
        @Test
        fun `bannerOf - should show in progress while a started build runs`() {
            // GIVEN
            val state = SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = null, isStartOpen = true)

            // WHEN
            val banner = SpecyPlanBuildMetadata.bannerOf(state = state, isBuildRunning = true)

            // THEN
            banner shouldBe SpecyPlanBuildBanner.InProgress
        }

        @Test
        fun `bannerOf - should hide a stale started line when no build runs`() {
            // GIVEN
            val state = SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = null, isStartOpen = true)

            // WHEN
            val banner = SpecyPlanBuildMetadata.bannerOf(state = state, isBuildRunning = false)

            // THEN
            banner shouldBe SpecyPlanBuildBanner.None
        }

        @Test
        fun `bannerOf - should show the earlier end when a stale start hides nothing`() {
            // GIVEN
            val state = SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = "2026-12-28 09:30:00", isStartOpen = true)

            // WHEN
            val banner = SpecyPlanBuildMetadata.bannerOf(state = state, isBuildRunning = false)

            // THEN
            banner shouldBe SpecyPlanBuildBanner.Built(endedAt = "2026-12-28 09:30:00")
        }

        @Test
        fun `bannerOf - should show the end while another build runs`() {
            // GIVEN
            val state = SpecyPlanBuildState(lastStartedAt = started, lastEndedAt = ended, isStartOpen = false)

            // WHEN
            val banner = SpecyPlanBuildMetadata.bannerOf(state = state, isBuildRunning = true)

            // THEN
            banner shouldBe SpecyPlanBuildBanner.Built(endedAt = ended)
        }
    }

    @Nested
    inner class IsPlanFileOf {
        private val projectRoot = Path.of("/workspace/my-repo")

        @Test
        fun `isPlanFileOf - should accept a Markdown file directly in the plans folder`() {
            // GIVEN
            val file = projectRoot.resolve(".agents/plans/20261228-101105.plan.md")

            // WHEN
            val result = SpecyPlanBuildMetadata.isPlanFileOf(projectRoot = projectRoot, file = file)

            // THEN
            result shouldBe true
        }

        @Test
        fun `isPlanFileOf - should reject a nested file`() {
            // GIVEN
            val file = projectRoot.resolve(".agents/plans/archive/20261228-101105.plan.md")

            // WHEN
            val result = SpecyPlanBuildMetadata.isPlanFileOf(projectRoot = projectRoot, file = file)

            // THEN
            result shouldBe false
        }

        @Test
        fun `isPlanFileOf - should reject a non-Markdown file`() {
            // GIVEN
            val file = projectRoot.resolve(".agents/plans/notes.txt")

            // WHEN
            val result = SpecyPlanBuildMetadata.isPlanFileOf(projectRoot = projectRoot, file = file)

            // THEN
            result shouldBe false
        }

        @Test
        fun `isPlanFileOf - should reject a Markdown file outside the plans folder`() {
            // GIVEN
            val file = projectRoot.resolve("README.md")

            // WHEN
            val result = SpecyPlanBuildMetadata.isPlanFileOf(projectRoot = projectRoot, file = file)

            // THEN
            result shouldBe false
        }
    }

    @Nested
    inner class StepsRegression {
        @Test
        fun `steps - should not change when Metadata is appended`() {
            // GIVEN
            val content = "## User's plan prompt\n\nDo it\n\n# Plan\n\n- [ ] One\n- [x] Two\n"
            val before = WorkThreadPlanFileContent.steps(content = content)

            // WHEN
            val after = WorkThreadPlanFileContent.steps(
                content = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = started)
            )

            // THEN
            after shouldBe before
        }
    }
}