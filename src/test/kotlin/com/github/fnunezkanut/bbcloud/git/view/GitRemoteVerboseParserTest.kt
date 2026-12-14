package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitRemoteVerboseParserTest {
    @Test
    fun `parse - should collapse equal fetch and push urls`() {
        // GIVEN
        val output = "origin\tgit@bitbucket.org:x/y.git (fetch)\norigin\tgit@bitbucket.org:x/y.git (push)\n"

        // WHEN
        val result = GitRemoteVerboseParser.parse(output = output)

        // THEN
        result shouldBe mapOf("origin" to listOf("git@bitbucket.org:x/y.git"))
    }

    @Test
    fun `parse - should keep a different push url and the remote order`() {
        // GIVEN
        val output = "origin\thttps://a.example.com/x (fetch)\norigin\thttps://b.example.com/x (push)\n" +
            "team/up.stream\thttps://c.example.com/x (fetch)\n"

        // WHEN
        val result = GitRemoteVerboseParser.parse(output = output)

        // THEN
        result.entries.map { entry -> entry.key to entry.value } shouldBe listOf(
            "origin" to listOf("https://a.example.com/x", "https://b.example.com/x"),
            "team/up.stream" to listOf("https://c.example.com/x")
        )
    }

    @Test
    fun `parsePushUrls - should prefer the push url and fall back to fetch`() {
        // GIVEN
        val output = "origin\thttps://a.example.com/x (fetch)\norigin\thttps://b.example.com/x (push)\n" +
            "team/up.stream\thttps://c.example.com/x (fetch)\n"

        // WHEN
        val result = GitRemoteVerboseParser.parsePushUrls(output = output)

        // THEN
        result.entries.map { entry -> entry.key to entry.value } shouldBe listOf(
            "origin" to "https://b.example.com/x",
            "team/up.stream" to "https://c.example.com/x"
        )
    }

    @Test
    fun `parse - should skip blank and malformed lines`() {
        // GIVEN
        val output = "\nno tab here\n\turl (fetch)\norigin\t (fetch)\n"

        // WHEN
        val result = GitRemoteVerboseParser.parse(output = output)

        // THEN
        result shouldBe emptyMap()
    }
}