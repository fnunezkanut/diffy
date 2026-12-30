package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class WorkThreadTurnInstructionsTest {
    private val planFile = Path.of("/home/dev/repo/.agents/plans/login-fix.plan.md")
    private val projectRoot = Path.of("/home/dev/repo")

    private fun build(kind: WorkThreadTurnKind, userText: String?, ideTools: Boolean = false, attachments: List<Path> = emptyList()): String {
        return WorkThreadTurnInstructions.build(
            kind = kind,
            template = WorkThreadTurnInstructions.load(kind = kind),
            planFile = planFile,
            projectRoot = projectRoot,
            userText = userText,
            ideTools = ideTools,
            attachments = attachments
        )
    }

    @Nested
    inner class Attachments {
        @Test
        fun `build - should list the attached files for every kind of turn and leave them out without`() {
            // GIVEN
            val files = listOf(Path.of("/tmp/shot.png"), Path.of("/home/dev/repo/Foo.kt"))

            // WHEN
            val texts = WorkThreadTurnKind.entries.associateWith { kind -> build(kind = kind, userText = null, attachments = files) }
            val without = build(kind = WorkThreadTurnKind.Plan, userText = "Fix it")

            // THEN
            assertSoftly {
                texts.values.forEach { text ->
                    text shouldContain WorkThreadTurnInstructions.ATTACHMENTS_START
                    text shouldContain "- /tmp/shot.png"
                    text shouldContain "- /home/dev/repo/Foo.kt"
                    text shouldContain WorkThreadTurnInstructions.ATTACHMENTS_END
                }
                without shouldNotContain WorkThreadTurnInstructions.ATTACHMENTS_START
            }
        }

        @Test
        fun `build - should list attachments with custom instructions and keep replayDisplay on the user text`() {
            // GIVEN
            val custom = "${WorkThreadTurnInstructions.MARKER_PREFIX}clarify -->\nHello\n${WorkThreadTurnInstructions.USER_TEXT_SECTION}"

            // WHEN
            val text = WorkThreadTurnInstructions.build(
                kind = WorkThreadTurnKind.Clarify,
                template = custom,
                planFile = planFile,
                projectRoot = projectRoot,
                userText = "1a",
                ideTools = false,
                attachments = listOf(Path.of("/tmp/a.png"))
            )

            // THEN
            assertSoftly {
                text shouldContain "- /tmp/a.png"
                WorkThreadTurnInstructions.replayDisplay(sentText = text) shouldBe TurnDisplay.UserText(
                    kind = WorkThreadTurnKind.Clarify,
                    text = "1a"
                )
            }
        }
    }

    @Nested
    inner class Templates {
        @Test
        fun `load - should start every template with its marker and keep the placeholders`() {
            // GIVEN
            val kinds = WorkThreadTurnKind.entries

            // WHEN
            val templates = kinds.associateWith { kind -> WorkThreadTurnInstructions.load(kind = kind) }

            // THEN
            assertSoftly {
                templates.forEach { (kind, template) ->
                    template shouldStartWith "${WorkThreadTurnInstructions.MARKER_PREFIX}${kind.name.lowercase()} -->"
                    template shouldContain WorkThreadTurnInstructions.PLAN_FILE
                    template shouldContain WorkThreadTurnInstructions.PROJECT_ROOT
                    template shouldContain WorkThreadTurnInstructions.PROMPT_HEADING
                }
                templates.getValue(WorkThreadTurnKind.Plan) shouldContain "## Open questions"
                templates.getValue(WorkThreadTurnKind.Clarify) shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                templates.getValue(WorkThreadTurnKind.Implement) shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                templates.getValue(WorkThreadTurnKind.Implement) shouldContain WorkThreadTurnInstructions.IDE_TOOLS_SECTION
                templates.getValue(WorkThreadTurnKind.Plan) shouldNotContain WorkThreadTurnInstructions.IDE_TOOLS_SECTION
            }
        }

        @Test
        fun `load - should keep Plan and Clarify to the plan file and ship without skills or slash commands`() {
            // GIVEN
            val kinds = WorkThreadTurnKind.entries

            // WHEN
            val templates = kinds.associateWith { kind -> WorkThreadTurnInstructions.load(kind = kind) }
            val implementWithIdeTools = build(kind = WorkThreadTurnKind.Implement, userText = null, ideTools = true)

            // THEN
            assertSoftly {
                templates.getValue(WorkThreadTurnKind.Plan) shouldContain "you may edit only"
                templates.getValue(WorkThreadTurnKind.Clarify) shouldContain "you may edit only"
                (templates.values + implementWithIdeTools).forEach { template ->
                    template shouldNotContain "~/.kiro"
                    template.lowercase() shouldNotContain "skill"
                    template.lines().none { line -> line.trimStart().startsWith("/") } shouldBe true
                }
            }
        }

        @Test
        fun `load - should share one planning template for Plan and Clarify that asks questions and writes the slug`() {
            // GIVEN
            val plan = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Plan)
            val clarify = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Clarify)

            // WHEN
            val planBody = plan.substringAfter("-->")
            val clarifyBody = clarify.substringAfter("-->")

            // THEN
            assertSoftly {
                planBody shouldBe clarifyBody
                plan shouldNotContain WorkThreadTurnInstructions.TURN_KIND
                plan shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                plan shouldContain "(recommended)"
                plan shouldContain "## Open questions"
                plan shouldContain "stays in `## Open questions`"
                plan shouldContain "<!-- diffy:slug="
                plan shouldContain "Build Plan"
                WorkThreadTurnInstructions.replayDisplay(sentText = build(kind = WorkThreadTurnKind.Clarify, userText = null)) shouldBe
                    TurnDisplay.Automatic(kind = WorkThreadTurnKind.Clarify)
            }
        }

        @Test
        fun `load - should tell Implement to leave every change uncommitted`() {
            // GIVEN
            // WHEN
            val template = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Implement)

            // THEN
            assertSoftly {
                template shouldContain "Leave every change uncommitted"
                template shouldNotContain "git add -A"
                template shouldNotContain "git commit -"
            }
        }
    }

    @Nested
    inner class Build {
        @Test
        fun `build - should replace every placeholder with and without user text`() {
            // GIVEN
            val kinds = WorkThreadTurnKind.entries

            // WHEN
            val texts = kinds.flatMap { kind -> listOf(build(kind = kind, userText = null), build(kind = kind, userText = "1a, 2b")) }

            // THEN
            assertSoftly {
                texts.forEach { text ->
                    text shouldNotContain "{{"
                    text shouldContain planFile.toAbsolutePath().normalize().toString()
                    text shouldContain WorkThreadPlanFileContent.PROMPT_HEADING
                }
            }
        }

        @Test
        fun `build - should wrap the user's text and leave it out when blank`() {
            // GIVEN
            val userText = "  1a, 2c\nand keep it small  "

            // WHEN
            val withText = build(kind = WorkThreadTurnKind.Clarify, userText = userText)
            val blank = build(kind = WorkThreadTurnKind.Clarify, userText = "   ")

            // THEN
            assertSoftly {
                withText shouldContain "${WorkThreadTurnInstructions.USER_TEXT_START}\n1a, 2c\nand keep it small\n${WorkThreadTurnInstructions.USER_TEXT_END}"
                blank shouldNotContain WorkThreadTurnInstructions.USER_TEXT_START
            }
        }
    }

    @Nested
    inner class IdeTools {
        @Test
        fun `build - should leave the IDE tools out when they are not offered`() {
            // GIVEN
            val kinds = WorkThreadTurnKind.entries

            // WHEN
            val texts = kinds.map { kind -> build(kind = kind, userText = null, ideTools = false) }

            // THEN
            assertSoftly {
                texts.forEach { text ->
                    text shouldNotContain "intellij-ide"
                    text shouldNotContain "apply_patch"
                    text shouldNotContain "{{"
                    text shouldNotContain "\n\n\n"
                }
            }
        }

        @Test
        fun `build - should never give Plan and Clarify the IDE tools`() {
            // GIVEN
            val kinds = listOf(WorkThreadTurnKind.Plan, WorkThreadTurnKind.Clarify)

            // WHEN
            val texts = kinds.map { kind -> build(kind = kind, userText = null, ideTools = true) }

            // THEN
            assertSoftly {
                texts.forEach { text ->
                    text shouldNotContain "intellij-ide"
                    text shouldNotContain "apply_patch"
                    text shouldContain "you may edit only"
                }
            }
        }

        @Test
        fun `build - should give Implement the IDE editing tools`() {
            // GIVEN
            val planPath = planFile.toAbsolutePath().normalize().toString()

            // WHEN
            val text = build(kind = WorkThreadTurnKind.Implement, userText = "Skip step 3", ideTools = true)

            // THEN
            assertSoftly {
                text shouldContain "intellij-ide"
                text shouldContain "apply_patch"
                text shouldContain "create_new_file"
                text shouldContain "get_file_problems"
                text shouldContain "execute_tool"
                text shouldContain "own shell tool"
                text shouldContain "delete files including `$planPath`"
                text shouldNotContain "{{"
                WorkThreadTurnInstructions.replayDisplay(sentText = text) shouldBe
                    TurnDisplay.UserText(kind = WorkThreadTurnKind.Implement, text = "Skip step 3")
            }
        }
    }

    @Nested
    inner class ReplayDisplay {
        @Test
        fun `replayDisplay - should show the plan prompt for plan and unmarked messages`() {
            // GIVEN
            val plan = build(kind = WorkThreadTurnKind.Plan, userText = null)
            val unmarked = "**While planning you may edit only the plan.**"

            // WHEN
            val planDisplay = WorkThreadTurnInstructions.replayDisplay(sentText = plan)
            val unmarkedDisplay = WorkThreadTurnInstructions.replayDisplay(sentText = unmarked)

            // THEN
            assertSoftly {
                planDisplay shouldBe TurnDisplay.PlanPrompt
                unmarkedDisplay shouldBe TurnDisplay.PlanPrompt
            }
        }

        @Test
        fun `replayDisplay - should tell automatic turns from turns with the user's text`() {
            // GIVEN
            val answer = "1a\n2c, but keep the old API"
            val clarify = build(kind = WorkThreadTurnKind.Clarify, userText = null)
            val clarifyAnswer = build(kind = WorkThreadTurnKind.Clarify, userText = answer)
            val implement = build(kind = WorkThreadTurnKind.Implement, userText = null)
            val implementWithText = build(kind = WorkThreadTurnKind.Implement, userText = "Skip step 3")

            // WHEN
            val displays = listOf(clarify, clarifyAnswer, implement, implementWithText).map { text ->
                WorkThreadTurnInstructions.replayDisplay(sentText = text)
            }

            // THEN
            displays shouldBe listOf(
                TurnDisplay.Automatic(kind = WorkThreadTurnKind.Clarify),
                TurnDisplay.UserText(kind = WorkThreadTurnKind.Clarify, text = answer),
                TurnDisplay.Automatic(kind = WorkThreadTurnKind.Implement),
                TurnDisplay.UserText(kind = WorkThreadTurnKind.Implement, text = "Skip step 3")
            )
        }
    }

    @Nested
    inner class CustomTemplates {
        private fun marker(kind: WorkThreadTurnKind): String {
            return "${WorkThreadTurnInstructions.MARKER_PREFIX}${kind.name.lowercase()} -->"
        }

        @Test
        fun `load - should not mention vera, dejared or context7 and should prefer rg`() {
            // GIVEN
            val kinds = WorkThreadTurnKind.entries

            // WHEN
            val templates = kinds.associateWith { kind -> WorkThreadTurnInstructions.load(kind = kind) }

            // THEN
            assertSoftly {
                templates.forEach { (_, template) ->
                    template shouldNotContain "vera"
                    template shouldNotContain "dejared"
                    template shouldNotContain "context7"
                    template shouldContain "prefer `rg` (ripgrep) over `grep` when it is installed"
                }
            }
        }

        @Test
        fun `defaultEditableText - should drop the marker line and keep the placeholders`() {
            // GIVEN
            val templates = WorkThreadInstructionTemplate.entries

            // WHEN
            val texts = templates.associateWith { template -> WorkThreadTurnInstructions.defaultEditableText(template = template) }

            // THEN
            assertSoftly {
                texts.forEach { (_, text) ->
                    text shouldNotContain WorkThreadTurnInstructions.MARKER_PREFIX
                    text shouldContain WorkThreadTurnInstructions.PLAN_FILE
                    text shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                }
                WorkThreadTurnInstructions.isDefault(
                    template = WorkThreadInstructionTemplate.Plan,
                    text = texts.getValue(WorkThreadInstructionTemplate.Plan).replace("\n", "\r\n") + "  \n"
                ) shouldBe true
                WorkThreadTurnInstructions.isDefault(template = WorkThreadInstructionTemplate.Plan, text = "Other") shouldBe false
            }
        }

        @Test
        fun `load - should put custom text behind the turn marker`() {
            // GIVEN
            val customText = "Custom instructions\n\n${WorkThreadTurnInstructions.USER_TEXT_SECTION}\n\n${WorkThreadTurnInstructions.IDE_TOOLS_SECTION}"

            // WHEN
            val templates = WorkThreadTurnKind.entries.associateWith { kind -> WorkThreadTurnInstructions.load(kind = kind, customText = customText) }

            // THEN
            assertSoftly {
                templates.forEach { (kind, template) ->
                    template shouldStartWith "${marker(kind = kind)}\n\nCustom instructions"
                }
            }
        }

        @Test
        fun `load - should add the placeholders custom text leaves out`() {
            // GIVEN
            val customText = "Custom instructions"

            // WHEN
            val plan = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Plan, customText = customText)
            val clarify = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Clarify, customText = customText)
            val implement = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Implement, customText = customText)

            // THEN
            assertSoftly {
                plan shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                plan shouldNotContain WorkThreadTurnInstructions.IDE_TOOLS_SECTION
                clarify shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                implement shouldContain WorkThreadTurnInstructions.USER_TEXT_SECTION
                implement shouldContain WorkThreadTurnInstructions.IDE_TOOLS_SECTION
            }
        }

        @Test
        fun `load - should use the shipped template for blank custom text`() {
            // GIVEN
            val kinds = WorkThreadTurnKind.entries

            // WHEN / THEN
            assertSoftly {
                kinds.forEach { kind ->
                    WorkThreadTurnInstructions.load(kind = kind, customText = " \n") shouldBe WorkThreadTurnInstructions.load(kind = kind)
                    WorkThreadTurnInstructions.load(kind = kind, customText = null) shouldBe WorkThreadTurnInstructions.load(kind = kind)
                }
            }
        }

        @Test
        fun `load - should not repeat a marker pasted into custom text`() {
            // GIVEN
            val customText = "<!-- diffy:turn={{TURN_KIND}} -->\r\n\r\nCustom instructions"

            // WHEN
            val template = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Clarify, customText = customText)

            // THEN
            assertSoftly {
                template shouldStartWith "${marker(kind = WorkThreadTurnKind.Clarify)}\n\nCustom instructions"
                template.split(WorkThreadTurnInstructions.MARKER_PREFIX).size shouldBe 2
                template shouldNotContain "\r"
            }
        }

        @Test
        fun `build - should replay the user's text sent with a custom template`() {
            // GIVEN
            val template = WorkThreadTurnInstructions.load(kind = WorkThreadTurnKind.Implement, customText = "Only do what the plan says")

            // WHEN
            val sent = WorkThreadTurnInstructions.build(
                kind = WorkThreadTurnKind.Implement,
                template = template,
                planFile = planFile,
                projectRoot = projectRoot,
                userText = "Also fix the typo",
                ideTools = false
            )

            // THEN
            WorkThreadTurnInstructions.replayDisplay(sentText = sent) shouldBe
                TurnDisplay.UserText(kind = WorkThreadTurnKind.Implement, text = "Also fix the typo")
        }
    }

    @Nested
    inner class SkillCommand {
        @Test
        fun `withSkillCommand - should leave the text alone without a skill and prefix the command otherwise`() {
            // GIVEN
            val text = build(kind = WorkThreadTurnKind.Plan, userText = null)

            // WHEN
            val without = WorkThreadTurnInstructions.withSkillCommand(skillName = null, text = text)
            val with = WorkThreadTurnInstructions.withSkillCommand(skillName = "review", text = text)

            // THEN
            assertSoftly {
                without shouldBe text
                with shouldBe "/review $text"
            }
        }

        @Test
        fun `replayDisplay - should read prefixed turns the same as unprefixed ones`() {
            // GIVEN
            val texts = listOf(
                build(kind = WorkThreadTurnKind.Plan, userText = null),
                build(kind = WorkThreadTurnKind.Clarify, userText = "/review 1a"),
                build(kind = WorkThreadTurnKind.Clarify, userText = null),
                build(kind = WorkThreadTurnKind.Implement, userText = "/review Skip step 3")
            )

            // WHEN
            val plain = texts.map { text -> WorkThreadTurnInstructions.replayDisplay(sentText = text) }
            val prefixed = texts.map { text ->
                WorkThreadTurnInstructions.replayDisplay(sentText = WorkThreadTurnInstructions.withSkillCommand(skillName = "review", text = text))
            }

            // THEN
            assertSoftly {
                prefixed shouldBe plain
                plain[1] shouldBe TurnDisplay.UserText(kind = WorkThreadTurnKind.Clarify, text = "/review 1a")
                plain[2] shouldBe TurnDisplay.Automatic(kind = WorkThreadTurnKind.Clarify)
            }
        }

        @Test
        fun `replayDisplay - should show an unmarked text that starts with a path as the plan prompt`() {
            // WHEN
            val display = WorkThreadTurnInstructions.replayDisplay(sentText = "/tmp/x has the logs")

            // THEN
            display shouldBe TurnDisplay.PlanPrompt
        }
    }
}