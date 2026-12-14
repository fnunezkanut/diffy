package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewAuthorLabelsTest {
    @Test
    fun `authorCellText - should show only the name`() {
        // GIVEN
        val name = "Jane Doe"
        val email = "jane@example.com"

        // WHEN
        val result = authorCellText(authorName = name, authorEmail = email)

        // THEN
        result shouldBe "Jane Doe"
    }

    @Test
    fun `authorCellText - should fall back to the email when the name is blank`() {
        // GIVEN
        val name = "  "
        val email = "jane@example.com"

        // WHEN
        val result = authorCellText(authorName = name, authorEmail = email)

        // THEN
        result shouldBe email
    }

    @Test
    fun `authorIdentityLine - should show name and email`() {
        // GIVEN
        val name = "Jane Doe"
        val email = "jane@example.com"

        // WHEN
        val result = authorIdentityLine(authorName = name, authorEmail = email)

        // THEN
        result shouldBe "Jane Doe <jane@example.com>"
    }

    @Test
    fun `authorIdentityLine - should omit the brackets when the email is blank`() {
        // GIVEN
        val name = "Jane Doe"
        val email = ""

        // WHEN
        val result = authorIdentityLine(authorName = name, authorEmail = email)

        // THEN
        result shouldBe "Jane Doe"
    }

    @Test
    fun `bitbucketNameLine - should be null when the names match ignoring case, whitespace and Unicode form`() {
        // GIVEN
        val authorName = "  NUÑEZ   "
        val bitbucketDisplayName = "Nuñez"

        // WHEN
        val result = bitbucketNameLine(authorName = authorName, bitbucketDisplayName = bitbucketDisplayName)

        // THEN
        result.shouldBeNull()
    }

    @Test
    fun `bitbucketNameLine - should return the Bitbucket name when it differs`() {
        // GIVEN
        val authorName = "jdoe"
        val bitbucketDisplayName = "Jane Doe"

        // WHEN
        val result = bitbucketNameLine(authorName = authorName, bitbucketDisplayName = bitbucketDisplayName)

        // THEN
        result shouldBe "Jane Doe"
    }

    @Test
    fun `bitbucketNameLine - should be null without a match or a display name`() {
        // GIVEN
        val authorName = "Jane Doe"

        // WHEN
        val withoutMatch = bitbucketNameLine(authorName = authorName, bitbucketDisplayName = null)
        val withoutDisplayName = bitbucketNameLine(authorName = authorName, bitbucketDisplayName = "  ")

        // THEN
        withoutMatch.shouldBeNull()
        withoutDisplayName.shouldBeNull()
    }

    @Test
    fun `normalizeAuthorName - should treat composed and decomposed n with tilde as equal`() {
        // GIVEN
        val composed = "Nuñez"
        val decomposed = "Nuñez"

        // WHEN
        val normalizedComposed = normalizeAuthorName(value = composed)
        val normalizedDecomposed = normalizeAuthorName(value = decomposed)

        // THEN
        normalizedComposed shouldBe normalizedDecomposed
    }
}