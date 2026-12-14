package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.dp
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class AdaptiveHeaderControlsTest {
    @Test
    @OptIn(ExperimentalComposeUiApi::class)
    fun `layout - should adapt to the available width without measuring children twice`() {
        // GIVEN a header whose toolbar and options need more than one row at the initial width
        var headerWidth by mutableStateOf(value = 200)
        var toolbarPosition = Offset.Unspecified
        var optionsPosition = Offset.Unspecified
        val scene = ImageComposeScene(
            width = 300,
            height = 100
        ) {
            AdaptiveHeaderControls(
                modifier = Modifier.width(width = headerWidth.dp),
                toolbar = {
                    Box(
                        modifier = Modifier
                            .width(width = 150.dp)
                            .height(height = 20.dp)
                            .onGloballyPositioned { coordinates -> toolbarPosition = coordinates.positionInParent() }
                    )
                },
                options = {
                    Box(
                        modifier = Modifier
                            .width(width = 100.dp)
                            .height(height = 20.dp)
                            .onGloballyPositioned { coordinates -> optionsPosition = coordinates.positionInParent() }
                    )
                }
            )
        }

        try {
            // WHEN the scene lays out at the narrow width
            scene.render()

            // THEN each child is measured once and the options move below the toolbar
            assertSoftly {
                toolbarPosition shouldBe Offset(x = 0f, y = 0f)
                optionsPosition shouldBe Offset(x = 100f, y = 20f)
            }

            // WHEN the header becomes wide enough for both groups
            headerWidth = 300
            scene.render()

            // THEN the options return to the end of the toolbar row
            assertSoftly {
                toolbarPosition shouldBe Offset(x = 0f, y = 0f)
                optionsPosition shouldBe Offset(x = 200f, y = 0f)
            }
        } finally {
            scene.close()
        }
    }
}