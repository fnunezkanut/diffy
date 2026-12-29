package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class KiroCliSettingsTest {
    private var stored = ""
    private val writes = mutableListOf<String>()

    private fun settings(detected: Path?): KiroCliSettings {
        return KiroCliSettings(
            readPath = { stored },
            writePath = { path ->
                writes += path
                stored = path
            },
            detect = { detected }
        )
    }

    @Test
    fun `resolvedPath - should prefer the stored path`() {
        // GIVEN
        stored = "/opt/tools/kiro-cli"

        // WHEN
        val resolved = settings(detected = Path.of("/other/kiro-cli")).resolvedPath()

        // THEN
        resolved shouldBe "/opt/tools/kiro-cli"
    }

    @Test
    fun `autodetectIfUnset - should store the detected path when none is stored`() {
        // WHEN
        val detected = settings(detected = Path.of("/home/dev/.local/bin/kiro-cli")).autodetectIfUnset()

        // THEN
        assertSoftly {
            detected shouldBe "/home/dev/.local/bin/kiro-cli"
            writes shouldContainExactly listOf("/home/dev/.local/bin/kiro-cli")
        }
    }

    @Test
    fun `autodetectIfUnset - should write nothing when nothing is found or a path is stored`() {
        // WHEN
        val notFound = settings(detected = null).autodetectIfUnset()
        stored = "/opt/tools/kiro-cli"
        val alreadyStored = settings(detected = Path.of("/other/kiro-cli")).autodetectIfUnset()

        // THEN
        assertSoftly {
            notFound shouldBe null
            alreadyStored shouldBe null
            writes.shouldBeEmpty()
        }
    }
}