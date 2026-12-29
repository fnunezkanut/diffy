package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class SpecyPlanNameTest {
    @Test
    fun `initialBase - should format the local date and time`() {
        // GIVEN
        val instant = Instant.parse("2026-01-07T23:09:05Z")

        // WHEN
        val utc = SpecyPlanName.initialBase(now = instant, timeZone = TimeZone.UTC)
        val madrid = SpecyPlanName.initialBase(now = instant, timeZone = TimeZone.of("Europe/Madrid"))

        // THEN
        assertSoftly {
            utc shouldBe "20260107-230905"
            madrid shouldBe "20260108-000905"
        }
    }

    @Test
    fun `freeBase - should add a number when a plan of that name exists`() {
        // GIVEN
        val taken = setOf("20260107-230905", "20260107-230905-2")

        // WHEN
        val free = SpecyPlanName.freeBase(base = "20260107-230905") { name -> name in taken }
        val untouched = SpecyPlanName.freeBase(base = "20260107-230906") { name -> name in taken }

        // THEN
        assertSoftly {
            free shouldBe "20260107-230905-3"
            untouched shouldBe "20260107-230906"
        }
    }

    @Test
    fun `isCurrent and hasSlug - should tell new names from older Specy names`() {
        // WHEN / THEN
        assertSoftly {
            SpecyPlanName.isCurrent(name = "20260107-230905") shouldBe true
            SpecyPlanName.isCurrent(name = "20260107-230905-2") shouldBe true
            SpecyPlanName.isCurrent(name = "20260107-230905.AddLoginRetry") shouldBe true
            SpecyPlanName.isCurrent(name = "PROJ-482_login-fix") shouldBe false
            SpecyPlanName.isCurrent(name = "20260107-230905.Bad-Slug") shouldBe false
            SpecyPlanName.isCurrent(name = "20260107-230905." + "a".repeat(31)) shouldBe false
            SpecyPlanName.hasSlug(name = "20260107-230905") shouldBe false
            SpecyPlanName.hasSlug(name = "20260107-230905.AddLoginRetry") shouldBe true
        }
    }

    @Test
    fun `normalizeSlug - should keep ASCII letters and digits only, at most 30`() {
        // WHEN / THEN
        assertSoftly {
            SpecyPlanName.normalizeSlug(raw = "Add login retry (v2)!") shouldBe "Addloginretryv2"
            SpecyPlanName.normalizeSlug(raw = "é_ü-ß") shouldBe null
            SpecyPlanName.normalizeSlug(raw = "x".repeat(40)) shouldBe "x".repeat(30)
        }
    }

    @Test
    fun `slugFromPlan - should use the slug comment, then the first plan heading, then plan`() {
        // GIVEN
        val prompt = WorkThreadPlanFileContent.initial(prompt = "# not a heading\nFix the login")
        val withComment = "$prompt\n# Fix login\n\n- [ ] 1. Do it\n\n<!-- diffy:slug=FixLoginRetry -->\n"
        val withHeading = "$prompt\n# Fix the login retry\n\n- [ ] 1. Do it\n"
        val withBadComment = "$prompt\n# Fix it\n<!-- diffy:slug=*** -->\n"

        // WHEN / THEN
        assertSoftly {
            SpecyPlanName.slugFromPlan(content = withComment) shouldBe "FixLoginRetry"
            SpecyPlanName.slugFromPlan(content = withHeading) shouldBe "Fixtheloginretry"
            SpecyPlanName.slugFromPlan(content = withBadComment) shouldBe "Fixit"
            SpecyPlanName.slugFromPlan(content = prompt) shouldBe "plan"
        }
    }

    @Test
    fun `freeSlugName - should keep the timestamp and number a taken slug within 30 characters`() {
        // GIVEN
        val slug = "a".repeat(30)
        val taken = setOf("20260107-230905.$slug")

        // WHEN
        val free = SpecyPlanName.freeSlugName(base = "20260107-230905", slug = slug) { name -> name in taken }
        val first = SpecyPlanName.freeSlugName(base = "20260107-230905", slug = "Fix") { name -> name in taken }

        // THEN
        assertSoftly {
            free shouldBe "20260107-230905.${"a".repeat(29)}2"
            first shouldBe "20260107-230905.Fix"
            SpecyPlanName.isCurrent(name = free) shouldBe true
        }
    }

    @Test
    fun `timestampOf - should read the date of Specy names and plan_ names`() {
        // WHEN / THEN
        assertSoftly {
            SpecyPlanName.timestampOf(fileName = "20261228-101111.plan.md", timeZone = TimeZone.UTC) shouldBe Instant.parse("2026-12-28T10:11:11Z")
            SpecyPlanName.timestampOf(fileName = "20261228-101111-2.plan.md", timeZone = TimeZone.UTC) shouldBe Instant.parse("2026-12-28T10:11:11Z")
            SpecyPlanName.timestampOf(fileName = "20261228-101111.FixLogin.plan.md", timeZone = TimeZone.of("Europe/Madrid")) shouldBe
                Instant.parse("2026-12-28T09:11:11Z")
            SpecyPlanName.timestampOf(fileName = "plan_1798453529_specy-sessions.md", timeZone = TimeZone.UTC) shouldBe
                Instant.fromEpochSeconds(epochSeconds = 1_798_453_529)
        }
    }

    @Test
    fun `timestampOf - should give null for names without a valid date`() {
        // WHEN / THEN
        assertSoftly {
            SpecyPlanName.timestampOf(fileName = "20261328-101111.plan.md", timeZone = TimeZone.UTC) shouldBe null
            SpecyPlanName.timestampOf(fileName = "20261228-1011112.plan.md", timeZone = TimeZone.UTC) shouldBe null
            SpecyPlanName.timestampOf(fileName = "plan_abc_specy.md", timeZone = TimeZone.UTC) shouldBe null
            SpecyPlanName.timestampOf(fileName = "notes.md", timeZone = TimeZone.UTC) shouldBe null
        }
    }

    @Test
    fun `identityOf - should keep Specy names and name other files after themselves`() {
        // WHEN / THEN
        assertSoftly {
            SpecyPlanName.identityOf(fileName = "20261228-101111.plan.md") shouldBe SpecyPlanFileIdentity(recordName = "20261228-101111", planFileName = null)
            SpecyPlanName.identityOf(fileName = "login-retry.plan.md") shouldBe
                SpecyPlanFileIdentity(recordName = "login-retry.plan", planFileName = "login-retry.plan.md")
            SpecyPlanName.identityOf(fileName = "NOTES.MD") shouldBe SpecyPlanFileIdentity(recordName = "NOTES", planFileName = "NOTES.MD")
        }
    }
}