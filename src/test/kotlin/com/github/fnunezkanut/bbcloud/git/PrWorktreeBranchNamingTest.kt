package com.github.fnunezkanut.bbcloud.git

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PrWorktreeBranchNamingTest {
    @Nested
    inner class Suffix {
        @Test
        fun `suffixFor - should replace every slash with an underscore`() {
            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = "feature/PROJ-482_fix-login")

            // THEN
            suffix shouldBe "feature_PROJ-482_fix-login"
        }

        @Test
        fun `suffixFor - should trim whitespace and keep a short name as is`() {
            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = "  release/1.20.0  ")

            // THEN
            suffix shouldBe "release_1.20.0"
        }

        @Test
        fun `suffixFor - should keep exactly 50 code points unchanged`() {
            // GIVEN
            val name = "a".repeat(50)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe name
        }

        @Test
        fun `suffixFor - should cut 51 code points down to 50`() {
            // GIVEN
            val name = "a".repeat(51)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe "a".repeat(50)
        }

        @Test
        fun `suffixFor - should count slashes toward the 50 code points`() {
            // GIVEN
            val name = "feature/" + "b".repeat(60)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe "feature_" + "b".repeat(42)
            suffix.length shouldBe 50
        }

        @Test
        fun `suffixFor - should trim separators left at the cut`() {
            // GIVEN
            val name = "a".repeat(49) + "_-" + "z".repeat(20)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe "a".repeat(49)
        }

        @Test
        fun `suffixFor - should trim a dot lock left at the cut`() {
            // GIVEN
            val name = "a".repeat(45) + ".lock" + "z".repeat(20)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe "a".repeat(45)
        }

        @Test
        fun `suffixFor - should not split a surrogate pair at the cut`() {
            // GIVEN
            val emoji = "\uD83D\uDE00" // 😀, one code point made of two UTF-16 units
            val name = "a".repeat(49) + emoji + "z".repeat(20)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe "a".repeat(49) + emoji
            suffix.codePointCount(0, suffix.length) shouldBe 50
        }

        @Test
        fun `suffixFor - should keep an emoji that fits completely before the cut`() {
            // GIVEN
            val emoji = "\uD83D\uDE00"
            val name = "a".repeat(48) + emoji + "z".repeat(20)

            // WHEN
            val suffix = PrWorktreeBranchNaming.suffixFor(sourceBranch = name)

            // THEN
            suffix shouldBe "a".repeat(48) + emoji + "z"
            suffix.codePointCount(0, suffix.length) shouldBe 50
        }
    }

    @Nested
    inner class Aliases {
        @Test
        fun `aliasFor - should compose the full alias`() {
            // WHEN
            val alias = PrWorktreeBranchNaming.aliasFor(prNumber = 123, sourceBranch = "feature/PROJ-482_fix-login")

            // THEN
            alias shouldBe "diffy/pr123__feature_PROJ-482_fix-login"
        }

        @Test
        fun `aliasFor - should keep double underscores already present in the remote name`() {
            // WHEN
            val alias = PrWorktreeBranchNaming.aliasFor(prNumber = 7, sourceBranch = "bug__fix")

            // THEN
            alias shouldBe "diffy/pr7__bug__fix"
        }

        @Test
        fun `aliasFor - should fall back to the short alias for a blank source`() {
            // WHEN
            val alias = PrWorktreeBranchNaming.aliasFor(prNumber = 123, sourceBranch = "   ")

            // THEN
            alias shouldBe "diffy/pr123"
        }

        @Test
        fun `aliasFor - should fall back to the short alias when the cut leaves only separators`() {
            // GIVEN
            val name = "_".repeat(60)

            // WHEN
            val alias = PrWorktreeBranchNaming.aliasFor(prNumber = 123, sourceBranch = name)

            // THEN
            alias shouldBe "diffy/pr123"
        }

        @Test
        fun `aliasFor - should cap a long source name`() {
            // GIVEN
            val name = "PROJ-482_" + "c".repeat(80)

            // WHEN
            val alias = PrWorktreeBranchNaming.aliasFor(prNumber = 9, sourceBranch = name)

            // THEN
            alias shouldBe "diffy/pr9__PROJ-482_" + "c".repeat(41)
        }

        @Test
        fun `isAliasFor - should accept the full and short aliases with and without the refs prefix`() {
            // THEN
            assertSoftly {
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "diffy/pr123__a") shouldBe true
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "diffy/pr123") shouldBe true
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "refs/heads/diffy/pr123__a") shouldBe true
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "refs/heads/diffy/pr123") shouldBe true
            }
        }

        @Test
        fun `isAliasFor - should reject other pull requests the legacy name and unrelated branches`() {
            // THEN
            assertSoftly {
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "diffy/pr1234__a") shouldBe false
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "diffy/pr12__a") shouldBe false
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "feature/PROJ-482_fix") shouldBe false
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = null) shouldBe false
                PrWorktreeBranchNaming.isAliasFor(prNumber = 123, branchName = "diffy/pr123_") shouldBe false
            }
        }

        @Test
        fun `isAnyPullRequestAlias - should accept only separate pull request branches`() {
            // THEN
            assertSoftly {
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "diffy/pr1") shouldBe true
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "diffy/pr123__a_b") shouldBe true
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "refs/heads/diffy/pr1__a") shouldBe true
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "diffy/pr1__") shouldBe false
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "diffy/pr") shouldBe false
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "diffy/prx__a") shouldBe false
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "diffy/feature-x") shouldBe false
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = "feature/diffy/pr1__a") shouldBe false
                PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = null) shouldBe false
            }
        }
    }

    @Nested
    inner class ResolveLocalSource {
        private val existing = setOf("diffy/pr123__feature_PROJ-482_fix", "diffy/pr123")

        @Test
        fun `resolveLocalSource - should keep the checked-out legacy source name`() {
            // WHEN
            val resolved = PrWorktreeBranchNaming.resolveLocalSource(
                prNumber = 123,
                sourceBranch = "feature/PROJ-482_fix",
                currentBranch = "feature/PROJ-482_fix",
                localBranchExists = existing::contains
            )

            // THEN
            resolved shouldBe "feature/PROJ-482_fix"
        }

        @Test
        fun `resolveLocalSource - should keep the checked-out alias`() {
            // WHEN
            val resolved = PrWorktreeBranchNaming.resolveLocalSource(
                prNumber = 123,
                sourceBranch = "feature/PROJ-482_fix",
                currentBranch = "diffy/pr123",
                localBranchExists = existing::contains
            )

            // THEN
            resolved shouldBe "diffy/pr123"
        }

        @Test
        fun `resolveLocalSource - should use an existing full alias when the work tree is on another branch`() {
            // WHEN
            val resolved = PrWorktreeBranchNaming.resolveLocalSource(
                prNumber = 123,
                sourceBranch = "feature/PROJ-482_fix",
                currentBranch = "main",
                localBranchExists = existing::contains
            )

            // THEN
            resolved shouldBe "diffy/pr123__feature_PROJ-482_fix"
        }

        @Test
        fun `resolveLocalSource - should use the short alias when only it exists`() {
            // WHEN
            val resolved = PrWorktreeBranchNaming.resolveLocalSource(
                prNumber = 123,
                sourceBranch = "feature/PROJ-482_fix",
                currentBranch = null,
                localBranchExists = setOf("diffy/pr123")::contains
            )

            // THEN
            resolved shouldBe "diffy/pr123"
        }

        @Test
        fun `resolveLocalSource - should fall back to the legacy source name when no alias exists`() {
            // WHEN
            val resolved = PrWorktreeBranchNaming.resolveLocalSource(
                prNumber = 123,
                sourceBranch = "feature/PROJ-482_fix",
                currentBranch = "main",
                localBranchExists = emptySet<String>()::contains
            )

            // THEN
            resolved shouldBe "feature/PROJ-482_fix"
        }
    }
}