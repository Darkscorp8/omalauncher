package dev.omalauncher.ui.kit

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

internal data class LightFrame(val tint: Color, val spot: Offset, val radius: Float, val strength: Float, val size: Size = Size(240f, 120f))

internal fun oldLight(frame: LightFrame): Brush? =
    if (frame.strength > 0f) Brush.radialGradient(listOf(frame.tint.copy(alpha = 0.18f), Color.Transparent), frame.spot, frame.radius) else null

internal fun newLight(cache: GlassLightBrushes, frame: LightFrame): Brush? =
    if (frame.strength > 0f) cache.at(frame.tint, frame.spot, frame.radius, frame.size) else {
        cache.clear()
        null
    }

class GlassLightBrushesTest {
    @Test
    fun sameBrushDuringAlphaAnimationAndReleaseClears() {
        val cache = GlassLightBrushes()
        val frame = LightFrame(Color.White, Offset(32f, 18f), 220f, 1f)
        val brush = newLight(cache, frame)
        for (i in 1..120) {
            val current = frame.copy(strength = i / 120f)
            assertEquals(oldLight(current), newLight(cache, current))
            assertSame(brush, newLight(cache, current))
        }
        assertEquals(null, newLight(cache, frame.copy(strength = 0f)))
        assertNotSame(brush, newLight(cache, frame))
    }

    @Test
    fun actualShaderBrushRetainsSameSizeShaderAndSeparatesNodeCaches() {
        val cache = GlassLightBrushes()
        val otherCache = GlassLightBrushes()
        val size = Size(120f, 80f)
        val frame = LightFrame(Color.White, Offset(20f, 24f), 176f, 0.3f, size)
        val paint = Paint()
        val brush = cache.at(frame.tint, frame.spot, frame.radius, size)
        brush.applyTo(size, paint, frame.strength)
        val shader = paint.shader
        assertNotNull(shader)
        cache.at(frame.tint, frame.spot, frame.radius, size).applyTo(size, paint, 0.8f)
        assertSame(shader, paint.shader)
        otherCache.at(frame.tint, frame.spot, frame.radius, size).applyTo(size, paint, 0.8f)
        assertNotSame(shader, paint.shader)
        val resized = Size(160f, 90f)
        cache.at(frame.tint, frame.spot, frame.radius, resized).applyTo(resized, paint, 0.8f)
        assertNotSame(shader, paint.shader)
        cache.clear()
        val revived = cache.at(frame.tint, frame.spot, frame.radius, size)
        assertNotSame(brush, revived)
    }

    @Test
    fun exactBrushAcrossOriginThemeDensityAndSizeChanges() {
        val cache = GlassLightBrushes()
        val random = Random(0x474c4153)
        var frame = LightFrame(Color.White, Offset(20f, 30f), 88f, 0f)
        var previous: Brush? = null
        repeat(12000) {
            val oldFrame = frame
            frame = when (random.nextInt(9)) {
                0 -> frame.copy(tint = Color(random.nextInt()))
                1 -> frame.copy(spot = Offset(random.nextFloat() * 300, random.nextFloat() * 200))
                2 -> frame.copy(radius = 88f * (0.7f + random.nextFloat() * 4f))
                3 -> frame.copy(strength = 0f)
                4 -> frame.copy(size = Size(random.nextFloat() * 600 + 1, random.nextFloat() * 300 + 1))
                else -> frame.copy(strength = random.nextFloat())
            }
            val actual = newLight(cache, frame)
            assertEquals(oldLight(frame), actual)
            if (actual != null && previous != null) {
                val same = oldFrame.tint == frame.tint && oldFrame.spot == frame.spot && oldFrame.radius.toRawBits() == frame.radius.toRawBits() && oldFrame.size == frame.size
                if (same) assertSame(previous, actual) else assertNotSame(previous, actual)
            }
            previous = actual
        }
    }
}
