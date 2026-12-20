package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CheckActionIconKeyTest {
    @Test
    fun `checkActionIconKey - should mark only the rebase with AI action`() {
        // GIVEN
        val url = "https://bitbucket.org/w/r/pull-requests/1"

        // THEN
        assertSoftly {
            checkActionIconKey(action = CheckRowAction.RebaseWithAi) shouldBe DiffyPluginIcons.aiSparkle
            checkActionIconKey(action = CheckRowAction.OpenConflictsInBrowser(url = url)) shouldBe null
            checkActionIconKey(action = CheckRowAction.OpenInBitbucket(url = url)) shouldBe null
            checkActionIconKey(action = CheckRowAction.ScrollToSection(section = CheckSection.entries.first())) shouldBe null
        }
    }
}