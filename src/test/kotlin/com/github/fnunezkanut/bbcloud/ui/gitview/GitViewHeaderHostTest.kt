package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Dimension
import javax.swing.JComponent

@Tag("unit")
class GitViewHeaderHostTest {
    @Test
    fun `measuredSizeHost - should use the explicit initial size without measuring content`() {
        // GIVEN a hosted component that fails if Swing asks it to measure itself
        val content = measurementRejectingComponent()

        // WHEN the host is created with its first-pass height
        val host = measuredSizeHost(initialHeight = 32, content = content)

        // THEN the explicit size is returned without touching the content
        assertSoftly {
            host.preferredSize shouldBe Dimension(0, 32)
            host.minimumSize shouldBe Dimension(0, 0)
        }
    }

    @Test
    fun `measuredSizeHost - should keep the reported content size without measuring content`() {
        // GIVEN a host whose content cannot be measured by Swing
        val host = measuredSizeHost(initialHeight = 32, content = measurementRejectingComponent())

        // WHEN Compose reports the natural header size
        host.preferredSize = Dimension(640, 48)

        // THEN the reported size is used as-is
        host.preferredSize shouldBe Dimension(640, 48)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class)
    fun `naturalHeaderMeasurement - should report the full content height inside a one pixel wrapper`() {
        // GIVEN a header wrapper that only gives its content one pixel of height
        var measured = IntSize.Zero
        val scene = ImageComposeScene(
            width = 320,
            height = 1
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Top, unbounded = true)
            ) {
                Box(modifier = Modifier.onSizeChanged { size -> measured = size }) {
                    Box(modifier = Modifier.fillMaxWidth().height(47.dp))
                }
            }
        }

        try {
            // WHEN the scene lays out
            scene.render()

            // THEN the nested measurement reports the natural height, so the host can grow to fit it
            measured shouldBe IntSize(320, 47)
        } finally {
            scene.close()
        }
    }

    private fun measurementRejectingComponent(): JComponent {
        return object : JComponent() {
            override fun getPreferredSize(): Dimension {
                throw IllegalStateException("Compose content was measured during Swing layout")
            }

            override fun getMinimumSize(): Dimension {
                throw IllegalStateException("Compose content was measured during Swing layout")
            }
        }
    }
}