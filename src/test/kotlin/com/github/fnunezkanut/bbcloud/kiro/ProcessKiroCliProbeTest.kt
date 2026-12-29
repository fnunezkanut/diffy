package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

@Tag("unit")
class ProcessKiroCliProbeTest {
    @TempDir
    lateinit var folder: Path

    private val probe = ProcessKiroCliProbe()

    @Test
    fun `probe - should report NotSet for a blank path`() {
        // WHEN
        val status = probe.probe(path = "  ")

        // THEN
        status shouldBe KiroCliStatus.NotSet
    }

    @Test
    fun `probe - should report NotExecutable for a missing file`() {
        // GIVEN
        val missing = folder.resolve("kiro-cli").toString()

        // WHEN
        val status = probe.probe(path = missing)

        // THEN
        status shouldBe KiroCliStatus.NotExecutable(path = missing)
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun `probe - should report Found for a script that prints a version`() {
        // GIVEN
        val script = script(body = "echo 'kiro-cli 9.9.9'")

        // WHEN
        val status = probe.probe(path = script.toString())

        // THEN
        status shouldBe KiroCliStatus.Found(path = script.toString(), version = "9.9.9")
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun `probe - should report Failed for a script that exits with an error`() {
        // GIVEN
        val script = script(body = "exit 1")

        // WHEN
        val status = probe.probe(path = script.toString())

        // THEN
        status.shouldBeInstanceOf<KiroCliStatus.Failed>().exitCode shouldBe 1
    }

    private fun script(body: String): Path {
        val script = folder.resolve("kiro-cli")
        Files.writeString(script, "#!/bin/sh\n$body\n")
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"))
        return script
    }
}