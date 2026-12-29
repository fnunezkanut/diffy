package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.KiroSkill
import com.github.fnunezkanut.bbcloud.kiro.KiroSkillScope
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class SkillSlashQueryTest {
    private fun skill(name: String, description: String = ""): KiroSkill {
        return KiroSkill(name = name, description = description, skillFile = Path.of("/skills/$name/SKILL.md"), scope = KiroSkillScope.Global)
    }

    private fun find(text: String, caret: Int = text.length): SkillSlashQuery? {
        return SkillSlashQueryDetector.find(text = text, selectionStart = caret, selectionEnd = caret)
    }

    @Nested
    inner class Detector {
        @Test
        fun `find - should fire for a slash at the start or after leading whitespace`() {
            // GIVEN
            val atStart = "/pl"
            val afterWhitespace = "  \n/impl"

            // WHEN
            val first = find(text = atStart)
            val second = find(text = afterWhitespace)
            val onlySlash = find(text = "/")

            // THEN
            assertSoftly {
                first shouldBe SkillSlashQuery(anchorStart = 0, caret = 3, query = "pl")
                second shouldBe SkillSlashQuery(anchorStart = 3, caret = 8, query = "impl")
                onlySlash shouldBe SkillSlashQuery(anchorStart = 0, caret = 1, query = "")
            }
        }

        @Test
        fun `find - should not fire later in the text, in a path, after a space or with a selection`() {
            // GIVEN
            val later = "please run /plan"
            val path = "/src/main"
            val afterSpace = "/plan more"

            // WHEN
            val results = listOf(
                find(text = later),
                find(text = path),
                find(text = afterSpace),
                SkillSlashQueryDetector.find(text = "/plan", selectionStart = 1, selectionEnd = 3)
            )

            // THEN
            results shouldBe listOf(null, null, null, null)
        }
    }

    @Nested
    inner class Ranker {
        @Test
        fun `rank - should order name prefix, then name contains, then description matches`() {
            // GIVEN
            val skills = listOf(
                skill(name = "ijp", description = "A planning agent"),
                skill(name = "implement", description = "Runs a plan"),
                skill(name = "plan", description = "Planning agent"),
                skill(name = "review"),
                skill(name = "replan")
            )

            // WHEN
            val ranked = SkillSuggestionRanker.rank(skills = skills, query = "PLAN")
            val all = SkillSuggestionRanker.rank(skills = skills, query = "")

            // THEN
            assertSoftly {
                ranked.map { it.name } shouldBe listOf("plan", "replan", "ijp", "implement")
                all shouldBe skills
            }
        }

        @Test
        fun `matchRanges - should find every match ignoring case`() {
            // GIVEN
            val text = "Plan the plan"

            // WHEN
            val ranges = SkillSuggestionRanker.matchRanges(text = text, query = "plan")
            val empty = SkillSuggestionRanker.matchRanges(text = text, query = "")

            // THEN
            assertSoftly {
                ranges shouldBe listOf(0..3, 9..12)
                empty shouldBe emptyList()
            }
        }
    }

    @Nested
    inner class Tokens {
        @Test
        fun `insertSkill - should add one space, keep an existing one and place the caret after it`() {
            // GIVEN
            val bare = "/pl"
            val withSpace = "/pl more text"

            // WHEN
            val first = SkillSlashTokens.insertSkill(text = bare, query = find(text = bare)!!, skillName = "plan")
            val second = SkillSlashTokens.insertSkill(text = withSpace, query = find(text = withSpace, caret = 3)!!, skillName = "plan")

            // THEN
            assertSoftly {
                first shouldBe Pair("/plan ", 6)
                second shouldBe Pair("/plan more text", 6)
            }
        }

        @Test
        fun `leadingSkill - should find a known leading skill only`() {
            // GIVEN
            val skills = listOf(skill(name = "plan"), skill(name = "review"))

            // WHEN
            val known = SkillSlashTokens.leadingSkill(text = "/plan add a button", skills = skills)
            val bare = SkillSlashTokens.leadingSkill(text = "/review", skills = skills)
            val indented = SkillSlashTokens.leadingSkill(text = "\n  /plan\tnow", skills = skills)
            val unknown = SkillSlashTokens.leadingSkill(text = "/tmp/x is a path", skills = skills)
            val second = SkillSlashTokens.leadingSkill(text = "do it /plan", skills = skills)
            val caseDiffers = SkillSlashTokens.leadingSkill(text = "/Plan it", skills = skills)

            // THEN
            assertSoftly {
                known?.name shouldBe "plan"
                bare?.name shouldBe "review"
                indented?.name shouldBe "plan"
                unknown.shouldBeNull()
                second.shouldBeNull()
                caseDiffers.shouldBeNull()
            }
        }
    }
}