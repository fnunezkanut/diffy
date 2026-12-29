package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliMinimumVersionTest {
    @Test
    fun `isOlder - should report versions below 3_13_0`() {
        // WHEN / THEN
        assertSoftly {
            KiroCliMinimumVersion.isOlder(version = "3.12.9") shouldBe true
            KiroCliMinimumVersion.isOlder(version = "2.99.0") shouldBe true
            KiroCliMinimumVersion.isOlder(version = "3.9") shouldBe true
            KiroCliMinimumVersion.isOlder(version = "v3.12.0") shouldBe true
        }
    }

    @Test
    fun `isOlder - should accept 3_13_0 and newer`() {
        // WHEN / THEN
        assertSoftly {
            KiroCliMinimumVersion.isOlder(version = "3.13.0") shouldBe false
            KiroCliMinimumVersion.isOlder(version = "3.13") shouldBe false
            KiroCliMinimumVersion.isOlder(version = "3.13.0-beta") shouldBe false
            KiroCliMinimumVersion.isOlder(version = "3.13.1") shouldBe false
            KiroCliMinimumVersion.isOlder(version = "3.20.0") shouldBe false
            KiroCliMinimumVersion.isOlder(version = "4.0.0") shouldBe false
        }
    }

    @Test
    fun `isSupported - should offer Specy only for a found kiro-cli at 3_13_0 or newer`() {
        // WHEN / THEN
        assertSoftly {
            KiroCliMinimumVersion.isSupported(status = KiroCliStatus.Found(path = "/bin/kiro-cli", version = "3.13.0")) shouldBe true
            KiroCliMinimumVersion.isSupported(status = KiroCliStatus.Found(path = "/bin/kiro-cli", version = "3.12.4")) shouldBe false
            KiroCliMinimumVersion.isSupported(status = KiroCliStatus.NotSet) shouldBe false
            KiroCliMinimumVersion.isSupported(status = KiroCliStatus.Checking) shouldBe false
            KiroCliMinimumVersion.isSupported(status = KiroCliStatus.Failed(path = "/bin/kiro-cli", exitCode = 1)) shouldBe false
        }
    }

    @Test
    fun `isOlder - should not warn about a version it cannot read`() {
        // WHEN / THEN
        assertSoftly {
            KiroCliMinimumVersion.isOlder(version = "") shouldBe false
            KiroCliMinimumVersion.isOlder(version = "nightly") shouldBe false
        }
    }
}