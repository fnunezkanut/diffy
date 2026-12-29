package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

@Tag("unit")
class ProcessKiroCliLoginProbeTest {
    @TempDir
    lateinit var folder: Path

    private val probe = ProcessKiroCliLoginProbe()

    @Test
    fun `probe - should report Unknown for a blank path`() {
        // WHEN
        val status = probe.probe(path = "  ")

        // THEN
        status shouldBe KiroCliLoginStatus.Unknown
    }

    @Test
    fun `probe - should report Unknown for a missing file`() {
        // WHEN
        val status = probe.probe(path = folder.resolve("kiro-cli").toString())

        // THEN
        status shouldBe KiroCliLoginStatus.Unknown
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun `probe - should run whoami as JSON and report LoggedIn`() {
        // GIVEN
        val script = script(
            body =
                """
                if [ "${'$'}1 ${'$'}2 ${'$'}3" != "whoami --format json" ]; then exit 3; fi
                echo '{"accountType":"IamIdentityCenter","email":"user@example.com"}'
                echo ''
                echo 'Profile:'
                """.trimIndent()
        )

        // WHEN
        val status = probe.probe(path = script.toString())

        // THEN
        status shouldBe KiroCliLoginStatus.LoggedIn(accountType = "IamIdentityCenter")
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun `probe - should report NotLoggedIn when whoami finds no account`() {
        // GIVEN
        val script = script(body = "echo '{\"account\":null}' >&2\nexit 1")

        // WHEN
        val status = probe.probe(path = script.toString())

        // THEN
        status shouldBe KiroCliLoginStatus.NotLoggedIn
    }

    private fun script(body: String): Path {
        val script = folder.resolve("kiro-cli")
        Files.writeString(script, "#!/bin/sh\n$body\n")
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"))
        return script
    }
}