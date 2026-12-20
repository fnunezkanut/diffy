package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitScopedUserConfigParserTest {
    @Test
    fun `parseScopedUserConfig - should let the last value of each scope group win`() {
        // GIVEN
        val output = "global\tuser.name First Global\n" +
            "local\tuser.name First Local\n" +
            "global\tuser.name Jane Doe\n" +
            "local\tuser.name Work Name\n" +
            "global\tuser.email jane@example.com\n" +
            "local\tuser.email work@example.com\n"

        // WHEN
        val settings = GitScopedUserConfigParser.parseScopedUserConfig(output = output)

        // THEN
        settings shouldBe GitCommitAuthorSettings(
            repositoryName = "Work Name",
            repositoryEmail = "work@example.com",
            inheritedName = "Jane Doe",
            inheritedEmail = "jane@example.com"
        )
    }

    @Test
    fun `parseScopedUserConfig - should treat local and worktree as repository and other scopes as inherited`() {
        // GIVEN
        val output = "system\tuser.name System Name\n" +
            "global\tuser.name Global Name\n" +
            "command\tuser.email command@example.com\n" +
            "future\tuser.email future@example.com\n" +
            "worktree\tuser.name Worktree Name\n" +
            "local\tuser.email local@example.com\n"

        // WHEN
        val settings = GitScopedUserConfigParser.parseScopedUserConfig(output = output)

        // THEN
        settings shouldBe GitCommitAuthorSettings(
            repositoryName = "Worktree Name",
            repositoryEmail = "local@example.com",
            inheritedName = "Global Name",
            inheritedEmail = "future@example.com"
        )
    }

    @Test
    fun `parseScopedUserConfig - should keep spaces in values and parse an empty value`() {
        // GIVEN
        val output = "global\tuser.name Jane Q Public\nglobal\tuser.email\n"

        // WHEN
        val settings = GitScopedUserConfigParser.parseScopedUserConfig(output = output)

        // THEN
        settings shouldBe GitCommitAuthorSettings(
            repositoryName = null,
            repositoryEmail = null,
            inheritedName = "Jane Q Public",
            inheritedEmail = ""
        )
    }

    @Test
    fun `parseScopedUserConfig - should ignore malformed lines and match keys case-insensitively`() {
        // GIVEN
        val output = "\n" +
            "no tab here\n" +
            "\tuser.name No Scope\n" +
            "global\t\n" +
            "GLOBAL\tUSER.NAME Jane Doe\n" +
            "GLOBAL\tUSER.EMAIL jane@example.com\n"

        // WHEN
        val settings = GitScopedUserConfigParser.parseScopedUserConfig(output = output)

        // THEN
        settings shouldBe GitCommitAuthorSettings(
            repositoryName = null,
            repositoryEmail = null,
            inheritedName = "Jane Doe",
            inheritedEmail = "jane@example.com"
        )
    }
}