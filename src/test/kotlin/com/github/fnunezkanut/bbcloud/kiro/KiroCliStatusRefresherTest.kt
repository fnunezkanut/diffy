package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class KiroCliStatusRefresherTest {
    private var stored = ""
    private val probed = mutableListOf<String>()

    private fun refresher(detected: Path?): KiroCliStatusRefresher {
        val settings = KiroCliSettings(
            readPath = { stored },
            writePath = { path -> stored = path },
            detect = { detected }
        )
        return KiroCliStatusRefresher(
            settings = settings,
            probe = { path ->
                probed += path
                KiroCliStatus.Found(path = path, version = "1.0.0")
            }
        )
    }

    @Test
    fun `refresh - should autodetect, store and probe the detected path`() {
        // WHEN
        val status = refresher(detected = Path.of("/home/dev/.local/bin/kiro-cli")).refresh()

        // THEN
        assertSoftly {
            stored shouldBe "/home/dev/.local/bin/kiro-cli"
            probed shouldContainExactly listOf("/home/dev/.local/bin/kiro-cli")
            status shouldBe KiroCliStatus.Found(path = "/home/dev/.local/bin/kiro-cli", version = "1.0.0")
        }
    }

    @Test
    fun `refresh - should probe the stored path as it is`() {
        // GIVEN
        stored = "/opt/tools/kiro-cli"

        // WHEN
        refresher(detected = Path.of("/other/kiro-cli")).refresh()

        // THEN
        probed shouldContainExactly listOf("/opt/tools/kiro-cli")
    }

    @Test
    fun `refresh - should report NotSet when nothing is stored or found`() {
        // WHEN
        val status = refresher(detected = null).refresh()

        // THEN
        assertSoftly {
            status shouldBe KiroCliStatus.NotSet
            stored shouldBe ""
            probed.shouldBeEmpty()
        }
    }
}