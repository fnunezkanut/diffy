package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.KiroSkill
import com.github.fnunezkanut.bbcloud.kiro.KiroSkillScope
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class SkillSuggestionsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun skill(name: String): KiroSkill {
        return KiroSkill(name = name, description = "", skillFile = Path.of("/skills/$name/SKILL.md"), scope = KiroSkillScope.Global)
    }

    private fun suggestions(skills: List<KiroSkill>): SkillSuggestions {
        return SkillSuggestions(loadSkills = { skills }, ioDispatcher = Dispatchers.Unconfined)
    }

    private fun SkillSuggestions.type(text: String) {
        onEditorChanged(text = text, selectionStart = text.length, selectionEnd = text.length, coroutineScope = scope)
    }

    @Test
    fun `onEditorChanged - should open for a leading slash and close when the query ends`() {
        // GIVEN
        val suggestions = suggestions(skills = listOf(skill(name = "plan"), skill(name = "review")))

        // WHEN
        suggestions.type(text = "/")
        val opened = suggestions.state.value
        suggestions.type(text = "/re")
        val filtered = suggestions.state.value
        suggestions.type(text = "/re ")
        val closed = suggestions.state.value

        // THEN
        assertSoftly {
            opened.isOpen shouldBe true
            opened.hasSkills shouldBe true
            opened.items.map { it.name } shouldBe listOf("plan", "review")
            filtered.items.map { it.name } shouldBe listOf("review")
            closed.isOpen shouldBe false
            suggestions.skills().size shouldBe 2
        }
    }

    @Test
    fun `moveSelection - should wrap around`() {
        // GIVEN
        val suggestions = suggestions(skills = listOf(skill(name = "a"), skill(name = "b"), skill(name = "c")))
        suggestions.type(text = "/")

        // WHEN
        suggestions.moveSelection(delta = -1)
        val wrappedBack = suggestions.selected()?.name
        suggestions.moveSelection(delta = 1)
        val wrappedForward = suggestions.selected()?.name

        // THEN
        assertSoftly {
            wrappedBack shouldBe "c"
            wrappedForward shouldBe "a"
        }
    }

    @Test
    fun `dismiss - should keep the list closed for the same slash and reopen for a new one`() {
        // GIVEN
        val suggestions = suggestions(skills = listOf(skill(name = "plan")))
        suggestions.type(text = "/p")

        // WHEN
        suggestions.dismiss(byUser = true)
        suggestions.type(text = "/pl")
        val sameAnchor = suggestions.state.value.isOpen
        suggestions.type(text = "")
        suggestions.type(text = "/")
        val newSlash = suggestions.state.value.isOpen

        // THEN
        assertSoftly {
            sameAnchor shouldBe false
            newSlash shouldBe true
        }
    }

    @Test
    fun `onEditorChanged - should never open without skills`() {
        // GIVEN
        val suggestions = suggestions(skills = emptyList())

        // WHEN
        suggestions.type(text = "/")

        // THEN
        assertSoftly {
            suggestions.state.value.isOpen shouldBe false
            suggestions.state.value.hasSkills shouldBe false
        }
    }
}