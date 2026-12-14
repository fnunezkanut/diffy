package com.github.fnunezkanut.bbcloud.external

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class DiffyCloneRequestValidatorTest {
    private fun valid(workspace: String, repoSlug: String): DiffyCloneRequestValidation {
        return DiffyCloneRequestValidation.Valid(request = DiffyCloneRequest(workspace = workspace, repoSlug = repoSlug))
    }

    private fun rejected(message: String): DiffyCloneRequestValidation {
        return DiffyCloneRequestValidation.Rejected(message = message)
    }

    @Test
    fun `validate - should accept a well-formed body`() {
        // GIVEN
        val body = """{"workspace":"acme","repo":"my-repo.name_1"}"""

        // WHEN
        val result = DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = "acme")

        // THEN
        result shouldBe valid(workspace = "acme", repoSlug = "my-repo.name_1")
    }

    @Test
    fun `validate - should ignore extra fields`() {
        // GIVEN
        val body = """{"workspace":"acme","repo":"repo","pr":7,"extra":{"nested":true}}"""

        // WHEN
        val result = DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = "acme")

        // THEN
        result shouldBe valid(workspace = "acme", repoSlug = "repo")
    }

    @Test
    fun `validate - should reject a json array`() {
        DiffyCloneRequestValidator.validate(body = "[]", configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REQUEST)
    }

    @Test
    fun `validate - should reject malformed json`() {
        DiffyCloneRequestValidator.validate(body = "{not json", configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REQUEST)
    }

    @Test
    fun `validate - should reject when no workspace is configured`() {
        // GIVEN
        val body = """{"workspace":"acme","repo":"repo"}"""

        // WHEN / THEN
        DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = null) shouldBe
            rejected(message = DiffyOpenRequestValidator.WRONG_WORKSPACE)
    }

    @Test
    fun `validate - should reject a blank configured workspace`() {
        // GIVEN
        val body = """{"workspace":"acme","repo":"repo"}"""

        // WHEN / THEN
        DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = "  ") shouldBe
            rejected(message = DiffyOpenRequestValidator.WRONG_WORKSPACE)
    }

    @Test
    fun `validate - should reject a different workspace`() {
        // GIVEN
        val body = """{"workspace":"other","repo":"repo"}"""

        // WHEN / THEN
        DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.WRONG_WORKSPACE)
    }

    @Test
    fun `validate - should accept a workspace that differs only in case and return the configured spelling`() {
        // GIVEN
        val body = """{"workspace":"ACME","repo":"repo"}"""

        // WHEN
        val result = DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = "acme")

        // THEN
        result shouldBe valid(workspace = "acme", repoSlug = "repo")
    }

    @Test
    fun `validate - should reject a missing repo`() {
        DiffyCloneRequestValidator.validate(body = """{"workspace":"acme"}""", configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
    }

    @Test
    fun `validate - should reject a numeric repo`() {
        DiffyCloneRequestValidator.validate(body = """{"workspace":"acme","repo":5}""", configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
    }

    @Test
    fun `validate - should reject dot and dot-dot repos`() {
        // GIVEN
        val dot = """{"workspace":"acme","repo":"."}"""
        val dotDot = """{"workspace":"acme","repo":".."}"""

        // WHEN / THEN
        DiffyCloneRequestValidator.validate(body = dot, configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
        DiffyCloneRequestValidator.validate(body = dotDot, configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
    }

    @Test
    fun `validate - should reject a repo with a slash or a space`() {
        // GIVEN
        val slash = """{"workspace":"acme","repo":"a/b"}"""
        val space = """{"workspace":"acme","repo":"a b"}"""

        // WHEN / THEN
        DiffyCloneRequestValidator.validate(body = slash, configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
        DiffyCloneRequestValidator.validate(body = space, configuredWorkspace = "acme") shouldBe
            rejected(message = DiffyOpenRequestValidator.INVALID_REPO)
    }
}