package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Path

@Tag("unit")
class KiroCliLocatorTest {
    private val home: Path = Path.of("/home/dev")

    @Test
    fun `candidates - should list PATH folders first and then the install folders`() {
        // GIVEN
        val pathValue = listOf("/usr/bin", "/opt/tools/bin").joinToString(separator = File.pathSeparator)

        // WHEN
        val candidates = KiroCliLocator.candidates(pathValue = pathValue, userHome = home, windowsExtensions = emptyList())

        // THEN
        candidates shouldContainExactly listOf(
            Path.of("/usr/bin/kiro-cli"),
            Path.of("/opt/tools/bin/kiro-cli"),
            Path.of("/home/dev/.local/bin/kiro-cli"),
            Path.of("/opt/homebrew/bin/kiro-cli"),
            Path.of("/usr/local/bin/kiro-cli")
        )
    }

    @Test
    fun `candidates - should skip relative PATH entries and remove duplicates`() {
        // GIVEN
        val pathValue = listOf("bin", "/usr/local/bin", "/usr/local/bin/").joinToString(separator = File.pathSeparator)

        // WHEN
        val candidates = KiroCliLocator.candidates(pathValue = pathValue, userHome = home, windowsExtensions = emptyList())

        // THEN
        candidates shouldContainExactly listOf(
            Path.of("/usr/local/bin/kiro-cli"),
            Path.of("/home/dev/.local/bin/kiro-cli"),
            Path.of("/opt/homebrew/bin/kiro-cli")
        )
    }

    @Test
    fun `candidates - should add the Windows extensions and skip the Unix install folders`() {
        // WHEN
        val candidates = KiroCliLocator.candidates(pathValue = null, userHome = home, windowsExtensions = listOf(".exe"))

        // THEN
        candidates shouldContainExactly listOf(
            Path.of("/home/dev/.local/bin/kiro-cli"),
            Path.of("/home/dev/.local/bin/kiro-cli.exe")
        )
    }

    @Test
    fun `detect - should return the first executable candidate or null`() {
        // GIVEN
        val first = Path.of("/a/kiro-cli")
        val second = Path.of("/b/kiro-cli")

        // WHEN
        val found = KiroCliLocator.detect(candidates = listOf(first, second), isExecutableFile = { path -> path == second })
        val missing = KiroCliLocator.detect(candidates = listOf(first, second), isExecutableFile = { false })

        // THEN
        assertSoftly {
            found shouldBe second
            missing shouldBe null
        }
    }
}