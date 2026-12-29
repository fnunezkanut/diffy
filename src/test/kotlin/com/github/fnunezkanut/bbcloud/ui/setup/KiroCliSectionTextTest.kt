package com.github.fnunezkanut.bbcloud.ui.setup

import com.github.fnunezkanut.bbcloud.DiffyBundle
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliSectionTextTest {
    @Test
    fun `kiroAccountTypeLabel - should name the known account types and keep unknown ones`() {
        // WHEN / THEN
        assertSoftly {
            kiroAccountTypeLabel(accountType = "IamIdentityCenter") shouldBe "IAM Identity Center"
            kiroAccountTypeLabel(accountType = "ApiKey") shouldBe "API key"
            kiroAccountTypeLabel(accountType = "BuilderId") shouldBe "Builder ID"
            kiroAccountTypeLabel(accountType = "Social") shouldBe "Social"
            kiroAccountTypeLabel(accountType = null).shouldBeNull()
            kiroAccountTypeLabel(accountType = " ").shouldBeNull()
        }
    }

    @Test
    fun `specy instructions help - should show the placeholders literally`() {
        // WHEN
        val plan = DiffyBundle.message("setup.specy.instructions.plan.help")
        val implement = DiffyBundle.message("setup.specy.instructions.implement.help")

        // THEN
        assertSoftly {
            plan shouldContain "{{PLAN_FILE}}"
            plan shouldContain "{{USER_TEXT_SECTION}}"
            implement shouldContain "{{IDE_TOOLS_SECTION}}"
            DiffyBundle.message("setup.section.kiroCli.title") shouldBe "Specy + Kiro cli [Optional feature]"
        }
    }
}