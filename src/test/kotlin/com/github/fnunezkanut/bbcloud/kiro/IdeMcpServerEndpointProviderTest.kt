package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class IdeMcpServerEndpointProviderTest {
    private val url = "http://127.0.0.1:64342/stream"

    @Test
    fun `ideMcpStreamUrl - should return the URL when enabled, granted and running`() {
        // GIVEN
        // WHEN
        val result = ideMcpStreamUrl(enabled = true, consentGranted = true, running = true, url = url)

        // THEN
        result shouldBe url
    }

    @Test
    fun `ideMcpStreamUrl - should return null when any condition is missing`() {
        // GIVEN
        // WHEN
        val disabled = ideMcpStreamUrl(enabled = false, consentGranted = true, running = true, url = url)
        val notGranted = ideMcpStreamUrl(enabled = true, consentGranted = false, running = true, url = url)
        val stopped = ideMcpStreamUrl(enabled = true, consentGranted = true, running = false, url = url)
        val blank = ideMcpStreamUrl(enabled = true, consentGranted = true, running = true, url = "  ")
        val missing = ideMcpStreamUrl(enabled = true, consentGranted = true, running = true, url = null)

        // THEN
        assertSoftly {
            disabled.shouldBeNull()
            notGranted.shouldBeNull()
            stopped.shouldBeNull()
            blank.shouldBeNull()
            missing.shouldBeNull()
        }
    }
}