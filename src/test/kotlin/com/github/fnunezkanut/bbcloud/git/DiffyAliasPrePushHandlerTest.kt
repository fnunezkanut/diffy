package com.github.fnunezkanut.bbcloud.git

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class DiffyAliasPrePushHandlerTest {
    @Test
    fun `blockedTargets - should block full and short aliases of any pull request`() {
        // WHEN
        val blocked = DiffyAliasPrePushHandler.blockedTargets(
            targetBranchNames = listOf("main", "diffy/pr9__feature_PROJ-482_fix", "diffy/pr12")
        )

        // THEN
        blocked shouldBe listOf("diffy/pr9__feature_PROJ-482_fix", "diffy/pr12")
    }

    @Test
    fun `blockedTargets - should block nothing for regular branches`() {
        // WHEN
        val blocked = DiffyAliasPrePushHandler.blockedTargets(
            targetBranchNames = listOf("main", "feature/diffy/pr9__x", "diffy/feature-x")
        )

        // THEN
        blocked.shouldBeEmpty()
    }

    @Test
    fun `blockedTargets - should not repeat a branch pushed twice`() {
        // WHEN
        val blocked = DiffyAliasPrePushHandler.blockedTargets(
            targetBranchNames = listOf("diffy/pr9__feature", "diffy/pr9__feature")
        )

        // THEN
        blocked shouldBe listOf("diffy/pr9__feature")
    }
}