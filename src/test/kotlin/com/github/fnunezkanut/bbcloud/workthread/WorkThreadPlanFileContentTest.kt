package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class WorkThreadPlanFileContentTest {
    @Nested
    inner class Initial {
        @Test
        fun `initial - should write the prompt section with normalized line breaks`() {
            // GIVEN
            val prompt = "  Add a login screen\r\nwith remember me  \r\n"

            // WHEN
            val content = WorkThreadPlanFileContent.initial(prompt = prompt)

            // THEN
            content shouldBe "## User's plan prompt\n\nAdd a login screen\nwith remember me\n"
        }

        @Test
        fun `initial - should escape prompt lines that start with a hash`() {
            // GIVEN
            val prompt = "Plan this\n## Not a heading\n  # indented"

            // WHEN
            val content = WorkThreadPlanFileContent.initial(prompt = prompt)

            // THEN
            content shouldBe "## User's plan prompt\n\nPlan this\n\\## Not a heading\n  \\# indented\n"
        }
    }

    @Nested
    inner class HasPlan {
        @Test
        fun `hasPlan - should be false for the prompt section alone, even with escaped headings`() {
            // GIVEN
            val promptOnly = WorkThreadPlanFileContent.initial(prompt = "Do it\n## Steps\nmore")

            // WHEN
            val result = WorkThreadPlanFileContent.hasPlan(content = promptOnly)

            // THEN
            result shouldBe false
        }

        @Test
        fun `hasPlan - should need text after a heading below the prompt`() {
            // GIVEN
            val prompt = WorkThreadPlanFileContent.initial(prompt = "Do it")
            val headingOnly = "$prompt\n## Steps\n\n"
            val withPlan = "$prompt\n## Steps\n\n- [ ] 1. Do it\n"

            // WHEN
            val headingResult = WorkThreadPlanFileContent.hasPlan(content = headingOnly)
            val planResult = WorkThreadPlanFileContent.hasPlan(content = withPlan)

            // THEN
            assertSoftly {
                headingResult shouldBe false
                planResult shouldBe true
            }
        }

        @Test
        fun `hasPlan - should treat a rewritten file without the prompt heading as a plan`() {
            // GIVEN
            val rewritten = "# My plan\n\n1. Step\n"

            // WHEN
            val rewrittenResult = WorkThreadPlanFileContent.hasPlan(content = rewritten)
            val blankResult = WorkThreadPlanFileContent.hasPlan(content = "  \n")

            // THEN
            assertSoftly {
                rewrittenResult shouldBe true
                blankResult shouldBe false
            }
        }
    }

    @Nested
    inner class Placeholder {
        private val placeholder = WorkThreadPlanFileContent.placeholder(workThreadName = "JIRA-123_test")

        @Test
        fun `placeholder - should hold the title and the hint`() {
            // GIVEN
            val name = "JIRA-123_test"

            // WHEN
            val content = WorkThreadPlanFileContent.placeholder(workThreadName = name)

            // THEN
            content shouldBe "# JIRA-123_test\n\nStart planning in the Specy window on the right side --->\n"
        }

        @Test
        fun `hasPlan - should be false while the hint line is in the file, whatever else it holds`() {
            // GIVEN
            val hint = WorkThreadPlanFileContent.PLACEHOLDER_HINT
            val crlf = "\r\n\r\n# JIRA-123_test\r\n\r\n\r\n  $hint  \r\n\r\n"
            val withNotes = "${placeholder}\nRemember the remember-me checkbox\n\n## Ideas\n\n- one\n"
            val titleChanged = "## Something else\n\nMy notes first\n\n$hint\n"

            // WHEN
            val results = listOf(placeholder, crlf, withNotes, titleChanged).map { content -> WorkThreadPlanFileContent.hasPlan(content = content) }

            // THEN
            results shouldBe listOf(false, false, false, false)
        }

        @Test
        fun `hasPlan - should be true once the hint line is removed or changed`() {
            // GIVEN
            val hintChanged = "# JIRA-123_test\n\nStart planning in the Specy window on the right side.\n"
            val hintRemoved = "# JIRA-123_test\n\nMy own notes\n"

            // WHEN
            val results = listOf(hintChanged, hintRemoved).map { content -> WorkThreadPlanFileContent.hasPlan(content = content) }

            // THEN
            results shouldBe listOf(true, true)
        }

        @Test
        fun `hasPlan - should be false for an empty file`() {
            // GIVEN
            val content = ""

            // WHEN
            val hasPlan = WorkThreadPlanFileContent.hasPlan(content = content)

            // THEN
            hasPlan shouldBe false
        }

        @Test
        fun `promptOf - should be null for the placeholder`() {
            // GIVEN
            val content = placeholder

            // WHEN
            val prompt = WorkThreadPlanFileContent.promptOf(content = content)

            // THEN
            prompt.shouldBeNull()
        }
    }

    @Nested
    inner class PromptOf {
        @Test
        fun `promptOf - should read back the prompt written by initial`() {
            // GIVEN
            val prompt = "Plan this\n## Not a heading\n  # indented"
            val content = WorkThreadPlanFileContent.initial(prompt = prompt) + "\n## Steps\n\n1. Step\n"

            // WHEN
            val result = WorkThreadPlanFileContent.promptOf(content = content)

            // THEN
            result shouldBe prompt
        }

        @Test
        fun `promptOf - should be null without the prompt heading`() {
            // GIVEN
            val content = "# Plan\n"

            // WHEN
            val result = WorkThreadPlanFileContent.promptOf(content = content)

            // THEN
            result.shouldBeNull()
        }
    }

    @Nested
    inner class UncheckedSteps {
        @Test
        fun `uncheckedSteps - should count unchecked tasks and nested substeps but not checked ones`() {
            // GIVEN
            val content = WorkThreadPlanFileContent.initial(prompt = "Fix the login") +
                "\n## Steps\n\n- [ ] 1. First\n  - [ ] 1.1. Nested\n  - [x] 1.2. Done\n* [ ] 2. Star\n+ [X] 3. Upper\n- [ ]4. No space\n"

            // WHEN
            val count = WorkThreadPlanFileContent.uncheckedSteps(content = content)

            // THEN
            count shouldBe 3
        }

        @Test
        fun `steps - should count checked and unchecked tasks but not the prompt or code fences`() {
            // GIVEN
            val content = WorkThreadPlanFileContent.initial(prompt = "- [ ] my own checkbox") +
                "\n## Steps\n\n- [ ] 1. First\n  - [x] 1.1. Done\n```\n- [ ] in code\n```\n"

            // WHEN
            val steps = WorkThreadPlanFileContent.steps(content = content)

            // THEN
            assertSoftly {
                steps.total shouldBe 2
                steps.unchecked shouldBe 1
            }
        }

        @Test
        fun `uncheckedSteps - should skip tasks in the prompt section and in code fences`() {
            // GIVEN
            val content = WorkThreadPlanFileContent.initial(prompt = "- [ ] my own checkbox") +
                "\n## Steps\n\n```\n- [ ] in code\n```\n~~~\n- [ ] also code\n~~~\n- [ ] real\n"

            // WHEN
            val count = WorkThreadPlanFileContent.uncheckedSteps(content = content)

            // THEN
            count shouldBe 1
        }

        @Test
        fun `uncheckedSteps - should count the whole file without a prompt heading, and nothing for the prompt alone`() {
            // GIVEN
            val rewritten = "# Plan\n\n- [ ] one\n- [ ] two\n"
            val promptOnly = WorkThreadPlanFileContent.initial(prompt = "- [ ] my own checkbox")

            // WHEN
            val rewrittenCount = WorkThreadPlanFileContent.uncheckedSteps(content = rewritten)
            val promptOnlyCount = WorkThreadPlanFileContent.uncheckedSteps(content = promptOnly)

            // THEN
            assertSoftly {
                rewrittenCount shouldBe 2
                promptOnlyCount shouldBe 0
            }
        }
    }

    @Nested
    inner class OpenQuestions {
        private val prompt = WorkThreadPlanFileContent.initial(prompt = "Fix it")

        @Test
        fun `openQuestions - should count numbered items and numbered subheadings`() {
            // GIVEN
            val content = "$prompt\n## Steps\n\n- [ ] 1. a\n\n" +
                "## Open questions\n\n1. First?\n   - 1a. yes\n2) Second?\n### 3. Third\n\n" +
                "## Edge cases\n\n1. not a question\n"

            // WHEN
            val count = WorkThreadPlanFileContent.openQuestions(content = content)

            // THEN
            count shouldBe 3
        }

        @Test
        fun `openQuestions - should be zero for none, a missing section, lettered options and bullets`() {
            // GIVEN
            val none = "$prompt\n## Open questions\n\nNone\n"
            val missing = "$prompt\n## Steps\n\n1. step\n"
            val bullets = "$prompt\n## Open questions\n\n- one?\n- a) option\n1a. option\n"

            // THEN
            assertSoftly {
                WorkThreadPlanFileContent.openQuestions(content = none) shouldBe 0
                WorkThreadPlanFileContent.openQuestions(content = missing) shouldBe 0
                WorkThreadPlanFileContent.openQuestions(content = bullets) shouldBe 0
            }
        }

        @Test
        fun `openQuestions - should ignore fenced code and the prompt section`() {
            // GIVEN
            val fenced = "$prompt\n## Open questions\n\n```\n1. in code\n```\n1. real\n"
            val inPrompt = WorkThreadPlanFileContent.initial(prompt = "## Open questions\n1. mine")

            // THEN
            assertSoftly {
                WorkThreadPlanFileContent.openQuestions(content = fenced) shouldBe 1
                WorkThreadPlanFileContent.openQuestions(content = inPrompt) shouldBe 0
            }
        }

        @Test
        fun `openQuestions - should match the heading case-insensitively and sum several sections`() {
            // GIVEN
            val content = "$prompt\n## OPEN QUESTIONS (2)\n\n1. a\n\n## Steps\n\n## Open questions\n\n1. b\n2. c\n"

            // WHEN
            val count = WorkThreadPlanFileContent.openQuestions(content = content)

            // THEN
            count shouldBe 3
        }
    }

    @Nested
    inner class OpenQuestionList {
        private val prompt = WorkThreadPlanFileContent.initial(prompt = "Fix it")

        @Test
        fun `openQuestionList - should read questions, options and the recommended marker`() {
            // GIVEN
            val content = "$prompt\n## Open questions\n\n" +
                "3. A file institution has a new id\n   but the same name. What should happen?\n" +
                "   - 3a Treat it as the stored institution. **(recommended)**\n" +
                "   - 3b Refuse the whole file.\n" +
                "4) Join instruments?\n" +
                "- **4a.** No, match by id only (recommended)\n" +
                "- 4b) Yes, when exactly one\n     stored instrument matches.\n" +
                "Recommended because ids are stable.\n\n" +
                "## Edge cases\n\n1. Gap\n   - 1a fix\n"

            // WHEN
            val questions = WorkThreadPlanFileContent.openQuestionList(content = content)

            // THEN
            questions shouldBe listOf(
                PlanQuestion(
                    number = 3,
                    text = "A file institution has a new id but the same name. What should happen?",
                    options = listOf(
                        PlanQuestionOption(label = "3a", text = "Treat it as the stored institution.", recommended = true),
                        PlanQuestionOption(label = "3b", text = "Refuse the whole file.", recommended = false)
                    )
                ),
                PlanQuestion(
                    number = 4,
                    text = "Join instruments?",
                    options = listOf(
                        PlanQuestionOption(label = "4a", text = "No, match by id only", recommended = true),
                        PlanQuestionOption(label = "4b", text = "Yes, when exactly one stored instrument matches.", recommended = false)
                    )
                )
            )
        }

        @Test
        fun `openQuestionList - should accept bare letters and numbered subheadings`() {
            // GIVEN
            val content = "$prompt\n## Open questions\n\n### 2. Pick a color\n\n- a) Red\n- (b) Blue (recommended)\n"

            // WHEN
            val questions = WorkThreadPlanFileContent.openQuestionList(content = content)

            // THEN
            questions shouldBe listOf(
                PlanQuestion(
                    number = 2,
                    text = "Pick a color",
                    options = listOf(
                        PlanQuestionOption(label = "2a", text = "Red", recommended = false),
                        PlanQuestionOption(label = "2b", text = "Blue", recommended = true)
                    )
                )
            )
        }

        @Test
        fun `openQuestionList - should drop questions without options and options of another number`() {
            // GIVEN
            val content = "$prompt\n## Open questions\n\n1. Free text question?\n2. Mixed up?\n- 3a wrong number\n3. Ok?\n- 3a yes\n"

            // WHEN
            val questions = WorkThreadPlanFileContent.openQuestionList(content = content)

            // THEN
            questions.map { question -> question.number } shouldBe listOf(3)
        }

        @Test
        fun `openQuestionList - should ignore fenced code, the prompt section and other sections`() {
            // GIVEN
            val fenced = "$prompt\n## Open questions\n\n```\n1. in code\n- 1a no\n```\n"
            val inPrompt = WorkThreadPlanFileContent.initial(prompt = "## Open questions\n1. mine\n- 1a yes")
            val otherSection = "$prompt\n## Edge cases\n\n1. Gap\n- 1a fix\n"

            // THEN
            assertSoftly {
                WorkThreadPlanFileContent.openQuestionList(content = fenced) shouldBe emptyList()
                WorkThreadPlanFileContent.openQuestionList(content = inPrompt) shouldBe emptyList()
                WorkThreadPlanFileContent.openQuestionList(content = otherSection) shouldBe emptyList()
            }
        }
    }

    @Test
    fun `initial - should list attached files after the prompt and not make a plan or steps`() {
        // GIVEN
        val files = listOf("/tmp/shot.png", "src/Foo.kt")

        // WHEN
        val content = WorkThreadPlanFileContent.initial(prompt = "Fix it", attachments = files)

        // THEN
        assertSoftly {
            content shouldBe "## User's plan prompt\n\nFix it\n\nAttached files:\n- /tmp/shot.png\n- src/Foo.kt\n"
            WorkThreadPlanFileContent.hasPlan(content = content) shouldBe false
            WorkThreadPlanFileContent.steps(content = content).total shouldBe 0
            WorkThreadPlanFileContent.promptOf(content = content)?.contains("- src/Foo.kt") shouldBe true
        }
    }
}