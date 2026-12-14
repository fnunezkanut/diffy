@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import org.jetbrains.jewel.foundation.theme.JewelTheme
import java.security.MessageDigest

private const val GRID_SIZE = 5
private const val MIRRORED_COLUMNS = 3
private const val FULL_HUE_DEGREES = 360f
private const val BYTE_RANGE = 255f
private const val INSET_RATIO = 0.1f

/** A deterministic avatar: a [hue] in degrees and a horizontally symmetric [GRID_SIZE] x [GRID_SIZE] grid of filled [cells] (row by row). */
data class IdenticonSpec(val hue: Float, val cells: List<List<Boolean>>)

/** Derives the identicon of an author from [email] alone (case and surrounding whitespace do not matter). Pure and local; nothing is sent anywhere. */
fun identiconSpec(email: String): IdenticonSpec {
    val digest = MessageDigest.getInstance("SHA-256").digest(email.trim().lowercase().toByteArray(Charsets.UTF_8))
    val hue = (digest[0].toInt() and 0xFF) / BYTE_RANGE * FULL_HUE_DEGREES
    val cells = (0 until GRID_SIZE).map { row ->
        val half = (0 until MIRRORED_COLUMNS).map { column ->
            val byte = digest[1 + row * MIRRORED_COLUMNS + column].toInt() and 0xFF
            byte % 2 == 0
        }
        half + half.take(GRID_SIZE - MIRRORED_COLUMNS).reversed()
    }
    return IdenticonSpec(hue = hue, cells = cells)
}

/** The round avatar of the commit author, drawn from [identiconSpec]. */
@Composable
internal fun GitViewIdenticon(email: String, size: Dp) {
    val spec = remember(email) { identiconSpec(email = email) }
    val dark = JewelTheme.isDark
    val background = Color.hsv(hue = spec.hue, saturation = 0.15f, value = if (dark) 0.30f else 0.95f)
    val foreground = Color.hsv(hue = spec.hue, saturation = 0.55f, value = if (dark) 0.80f else 0.60f)
    Canvas(modifier = Modifier.size(size = size).clip(shape = CircleShape)) {
        drawRect(color = background)
        val inset = this.size.width * INSET_RATIO
        val cell = (this.size.width - 2 * inset) / GRID_SIZE
        spec.cells.forEachIndexed { row, columns ->
            columns.forEachIndexed { column, filled ->
                if (filled) {
                    drawRect(
                        color = foreground,
                        topLeft = Offset(x = inset + column * cell, y = inset + row * cell),
                        size = Size(width = cell, height = cell)
                    )
                }
            }
        }
    }
}