package com.github.fnunezkanut.bbcloud.git

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class MergeConflictCheckResultTest {
    @Test
    fun `mergeConflictCheckResultOf - should report a clean merge for exit code 0`() {
        // GIVEN
        val exitCode = 0

        // WHEN
        val result = mergeConflictCheckResultOf(exitCode = exitCode)

        // THEN
        result shouldBe MergeConflictCheckResult.Clean
    }

    @Test
    fun `mergeConflictCheckResultOf - should report conflicts for exit code 1`() {
        // GIVEN
        val exitCode = 1

        // WHEN
        val result = mergeConflictCheckResultOf(exitCode = exitCode)

        // THEN
        result shouldBe MergeConflictCheckResult.Conflicts
    }

    @Test
    fun `mergeConflictCheckResultOf - should report unknown for error and missing exit codes`() {
        // GIVEN
        val exitCodes = listOf(128, 129, -1, null)

        // WHEN
        val results = exitCodes.map { exitCode -> mergeConflictCheckResultOf(exitCode = exitCode) }

        // THEN
        results shouldBe List(exitCodes.size) { MergeConflictCheckResult.Unknown }
    }
}