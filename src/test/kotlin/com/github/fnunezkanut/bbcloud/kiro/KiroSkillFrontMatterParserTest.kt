package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroSkillFrontMatterParserTest {
    @Test
    fun `parse - should read a plain name and description and skip nested blocks`() {
        // GIVEN
        val text = "---\nname: plan\ndescription: Plans the work  for an agent\nmetadata:\n  name: nested\n  version: \"2\"\n---\n\n# Plan\n"

        // WHEN
        val result = KiroSkillFrontMatterParser.parse(text = text)

        // THEN
        result shouldBe KiroSkillFrontMatterParser.FrontMatter(name = "plan", description = "Plans the work for an agent")
    }

    @Test
    fun `parse - should read quoted values with escapes`() {
        // GIVEN
        val double = "---\nname: \"review\"\ndescription: \"Says \\\"hi\\\" and \\\\ more\"\n---\n"
        val single = "---\nname: 'review'\ndescription: 'It''s a review'\n---\n"

        // WHEN
        val doubleResult = KiroSkillFrontMatterParser.parse(text = double)
        val singleResult = KiroSkillFrontMatterParser.parse(text = single)

        // THEN
        assertSoftly {
            doubleResult shouldBe KiroSkillFrontMatterParser.FrontMatter(name = "review", description = "Says \"hi\" and \\ more")
            singleResult shouldBe KiroSkillFrontMatterParser.FrontMatter(name = "review", description = "It's a review")
        }
    }

    @Test
    fun `parse - should join folded, literal and continued descriptions into one line`() {
        // GIVEN
        val folded = "---\nname: a\ndescription: >-\n  First line\n  second line\n---\n"
        val literal = "---\nname: b\ndescription: |\n  One\n\n  Two\n---\n"
        val continued = "---\nname: c\ndescription: Starts here\n  and goes on\n---\n"

        // WHEN
        val results = listOf(folded, literal, continued).map { text -> KiroSkillFrontMatterParser.parse(text = text)?.description }

        // THEN
        results shouldBe listOf("First line second line", "One Two", "Starts here and goes on")
    }

    @Test
    fun `parse - should accept CRLF line endings`() {
        // GIVEN
        val text = "---\r\nname: implement\r\ndescription: Runs a plan\r\n---\r\nBody"

        // WHEN
        val result = KiroSkillFrontMatterParser.parse(text = text)

        // THEN
        result shouldBe KiroSkillFrontMatterParser.FrontMatter(name = "implement", description = "Runs a plan")
    }

    @Test
    fun `parse - should give null without front matter and null values for missing keys`() {
        // GIVEN
        val noFrontMatter = "# Just a heading\nname: not front matter"
        val noName = "---\ndescription: Only a description\n---\n"

        // WHEN
        val missing = KiroSkillFrontMatterParser.parse(text = noFrontMatter)
        val withoutName = KiroSkillFrontMatterParser.parse(text = noName)

        // THEN
        assertSoftly {
            missing.shouldBeNull()
            withoutName shouldBe KiroSkillFrontMatterParser.FrontMatter(name = null, description = "Only a description")
        }
    }
}