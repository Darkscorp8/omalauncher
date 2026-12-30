package dev.omalauncher.ui.kit

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

internal class GlassLightBrushes {
    private var brush: Brush? = null
    private var tint = Color.Unspecified
    private var center = Offset.Unspecified
    private var radiusBits = 0
    private var drawSize = Size.Unspecified

    fun at(light: Color, spot: Offset, radius: Float, size: Size): Brush {
        val old = brush
        val bits = radius.toRawBits()
        if (old != null && tint == light && center == spot && radiusBits == bits && drawSize == size) return old
        return Brush.radialGradient(listOf(light.copy(alpha = 0.18f), Color.Transparent), spot, radius).also {
            brush = it
            tint = light
            center = spot
            radiusBits = bits
            drawSize = size
        }
    }

    fun clear() {
        brush = null
    }
}
