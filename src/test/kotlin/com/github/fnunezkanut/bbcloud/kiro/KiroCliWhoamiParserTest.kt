package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliWhoamiParserTest {
    @Test
    fun `parse - should report LoggedIn with the account type of an IAM Identity Center login`() {
        // GIVEN
        val stdout =
            """
            {"accountType":"IamIdentityCenter","startUrl":"https://example.awsapps.com/start","region":"us-east-1","email":"user@example.com"}

            Profile:
            Example profile
            """.trimIndent()

        // WHEN
        val status = KiroCliWhoamiParser.parse(exitCode = 0, stdout = stdout, stderr = "")

        // THEN
        status shouldBe KiroCliLoginStatus.LoggedIn(accountType = "IamIdentityCenter")
    }

    @Test
    fun `parse - should report LoggedIn for an API key`() {
        // WHEN
        val status = KiroCliWhoamiParser.parse(exitCode = 0, stdout = """{"accountType":"ApiKey","email":null}""", stderr = "")

        // THEN
        status shouldBe KiroCliLoginStatus.LoggedIn(accountType = "ApiKey")
    }

    @Test
    fun `parse - should report NotLoggedIn for a null account on stderr`() {
        // WHEN
        val status = KiroCliWhoamiParser.parse(exitCode = 1, stdout = "", stderr = """{"account":null}""")

        // THEN
        status shouldBe KiroCliLoginStatus.NotLoggedIn
    }

    @Test
    fun `parse - should report NotLoggedIn for the plain Not logged in message`() {
        // WHEN
        val status = KiroCliWhoamiParser.parse(exitCode = 1, stdout = "", stderr = "Not logged in")

        // THEN
        status shouldBe KiroCliLoginStatus.NotLoggedIn
    }

    @Test
    fun `parse - should report CheckFailed for output it does not understand`() {
        // WHEN
        val status = KiroCliWhoamiParser.parse(exitCode = 0, stdout = "something {not json", stderr = "")

        // THEN
        status shouldBe KiroCliLoginStatus.CheckFailed
    }

    @Test
    fun `parse - should report CheckFailed for an error without output`() {
        // WHEN
        val status = KiroCliWhoamiParser.parse(exitCode = 2, stdout = "", stderr = "")

        // THEN
        status shouldBe KiroCliLoginStatus.CheckFailed
    }
}