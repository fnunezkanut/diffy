package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitRefsOutputParserTest {
    private val f = GitViewRecordSeparators.FIELD
    private val r = GitViewRecordSeparators.RECORD

    private fun record(vararg fields: String): String {
        return fields.joinToString(f.toString()) + r + "\n"
    }

    @Test
    fun `parse - should read local, remote and tag refs`() {
        // GIVEN
        val output = record("refs/heads/1.19.0", "aaa", "", "origin/1.19.0", "[ahead 1, behind 2]", "*") +
            record("refs/heads/old", "bbb", "", "origin/old", "[gone]", " ") +
            record("refs/remotes/origin/main", "ccc", "", "", "", " ") +
            record("refs/tags/1.18.0", "tagobject", "commit123", "", "", " ")

        // WHEN
        val refs = GitRefsOutputParser.parse(output = output, remoteNames = listOf("origin"))

        // THEN
        refs shouldHaveSize 4
        assertSoftly {
            refs[0].kind shouldBe GitRefKind.LOCAL
            refs[0].shortName shouldBe "1.19.0"
            refs[0].isHead shouldBe true
            refs[0].ahead shouldBe 1
            refs[0].behind shouldBe 2
            refs[0].upstream shouldBe "origin/1.19.0"
            refs[1].upstreamGone shouldBe true
            refs[1].isHead shouldBe false
            refs[2].kind shouldBe GitRefKind.REMOTE
            refs[2].remote shouldBe "origin"
            refs[2].shortName shouldBe "origin/main"
            refs[3].kind shouldBe GitRefKind.TAG
            refs[3].targetHash shouldBe "commit123"
        }
    }

    @Test
    fun `parse - should use the object of a lightweight tag`() {
        // GIVEN
        val output = record("refs/tags/v1", "commitabc", "", "", "", " ")

        // WHEN
        val ref = GitRefsOutputParser.parse(output = output, remoteNames = emptyList()).single()

        // THEN
        ref.targetHash shouldBe "commitabc"
    }
}