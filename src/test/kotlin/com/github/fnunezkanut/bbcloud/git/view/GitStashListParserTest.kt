package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class GitStashListParserTest {
    @Test
    fun `parse - should read stash entries`() {
        // GIVEN
        val f = GitViewRecordSeparators.FIELD
        val r = GitViewRecordSeparators.RECORD
        val output = "stash@{0}${f}abc${f}1796200000${f}WIP on main: 33989af Merge$r\nstash@{1}${f}def${f}1796100000${f}On 1.19.0: test$r\n"

        // WHEN
        val stashes = GitStashListParser.parse(output = output)

        // THEN
        stashes shouldHaveSize 2
        assertSoftly(stashes.first()) {
            selector shouldBe "stash@{0}"
            hash shouldBe "abc"
            time shouldBe Instant.fromEpochSeconds(1796200000)
            message shouldBe "WIP on main: 33989af Merge"
        }
    }

    @Test
    fun `parse - should return nothing for empty output`() {
        // WHEN
        val stashes = GitStashListParser.parse(output = "")

        // THEN
        stashes shouldHaveSize 0
    }
}