package dev.omalauncher.widgets.render

import androidx.compose.ui.geometry.Offset
import kotlin.math.max

internal fun glassSample(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    radius: Float,
    band: Float,
): Offset {
    if (band <= 0f || radius <= 0f) return Offset(x, y)
    val dx = x - x.coerceIn(radius, max(radius, width - radius))
    val dy = y - y.coerceIn(radius, max(radius, height - radius))
    val length = kotlin.math.sqrt(dx * dx + dy * dy)
    if (length == 0f || radius - length >= band) return Offset(x, y)
    val t = (1f - (radius - length) / band).coerceIn(0f, 1f)
    val displacement = 0.85f * band * t * t / length
    return Offset(x + dx * displacement, y + dy * displacement)
}

internal enum class GlassMeshUpdate { NONE, TEXTURE, GEOMETRY_AND_TEXTURE }

internal class GlassMesh {
    val positions = FloatArray(SIDE * SIDE * 2)
    val texture = FloatArray(positions.size)
    private val samples = FloatArray(positions.size)
    private var ready = false
    private var widthBits = 0
    private var heightBits = 0
    private var radiusBits = 0
    private var bandBits = 0
    private var leftBits = 0
    private var topBits = 0
    private var scaleBits = 0
    private var xBits = 0
    private var yBits = 0

    fun update(
        width: Float,
        height: Float,
        radius: Float,
        band: Float,
        left: Float,
        top: Float,
        scale: Float,
        posX: Float,
        posY: Float,
    ): GlassMeshUpdate {
        val geometryChanged =
            !ready || width.toRawBits() != widthBits || height.toRawBits() != heightBits ||
                radius.toRawBits() != radiusBits || band.toRawBits() != bandBits
        val textureChanged =
            geometryChanged || left.toRawBits() != leftBits || top.toRawBits() != topBits ||
                scale.toRawBits() != scaleBits || posX.toRawBits() != xBits || posY.toRawBits() != yBits
        if (!textureChanged) return GlassMeshUpdate.NONE

        if (geometryChanged) {
            var i = 0
            for (row in 0 until SIDE) {
                val y = coordinate(row, height, radius)
                for (col in 0 until SIDE) {
                    val x = coordinate(col, width, radius)
                    val sample = glassSample(x, y, width, height, radius, band)
                    positions[i] = x
                    samples[i++] = sample.x
                    positions[i] = y
                    samples[i++] = sample.y
                }
            }
            widthBits = width.toRawBits()
            heightBits = height.toRawBits()
            radiusBits = radius.toRawBits()
            bandBits = band.toRawBits()
        }
        for (i in texture.indices step 2) {
            texture[i] = left + (posX + samples[i]) / scale
            texture[i + 1] = top + (posY + samples[i + 1]) / scale
        }
        leftBits = left.toRawBits()
        topBits = top.toRawBits()
        scaleBits = scale.toRawBits()
        xBits = posX.toRawBits()
        yBits = posY.toRawBits()
        ready = true
        return if (geometryChanged) GlassMeshUpdate.GEOMETRY_AND_TEXTURE else GlassMeshUpdate.TEXTURE
    }

    private fun coordinate(i: Int, extent: Float, radius: Float): Float =
        if (i <= STEPS) radius * i / STEPS else extent - radius * (SIDE - 1 - i) / STEPS

    companion object {
        private const val STEPS = 8
        private const val SIDE = 2 * (STEPS + 1)
        val indices = ShortArray((SIDE - 1) * (SIDE - 1) * 6) { i ->
            val cell = i / 6
            val top = cell + cell / (SIDE - 1)
            when (i % 6) {
                0 -> top
                1, 4 -> top + SIDE
                2, 3 -> top + 1
                else -> top + SIDE + 1
            }.toShort()
        }
    }
}
