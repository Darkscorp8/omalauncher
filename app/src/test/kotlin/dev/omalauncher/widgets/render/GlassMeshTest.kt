package dev.omalauncher.widgets.render

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

internal data class GlassFrame(
    val width: Float = 320f,
    val height: Float = 48f,
    val radius: Float = 24f,
    val band: Float = 14f,
    val left: Float = 17.25f,
    val top: Float = 3.75f,
    val scale: Float = 2.3f,
    val x: Float = 64.5f,
    val y: Float = 29.25f,
) {
    fun update(mesh: GlassMesh) = mesh.update(width, height, radius, band, left, top, scale, x, y)
}

internal class UncachedGlassMesh {
    val positions = FloatArray(18 * 18 * 2)
    val texture = FloatArray(positions.size)

    fun update(frame: GlassFrame) {
        val (width, height, radius, band, left, top, scale, posX, posY) = frame
        fun coordinate(i: Int, extent: Float): Float = if (i <= 8) radius * i / 8 else extent - radius * (17 - i) / 8
        var i = 0
        for (row in 0 until 18) {
            val y = coordinate(row, height)
            for (col in 0 until 18) {
                val x = coordinate(col, width)
                var sampleX = x
                var sampleY = y
                if (band > 0f && radius > 0f) {
                    val dx = x - x.coerceIn(radius, max(radius, width - radius))
                    val dy = y - y.coerceIn(radius, max(radius, height - radius))
                    val length = sqrt(dx * dx + dy * dy)
                    if (length != 0f && radius - length < band) {
                        val t = (1f - (radius - length) / band).coerceIn(0f, 1f)
                        val displacement = 0.85f * band * t * t / length
                        sampleX = x + dx * displacement
                        sampleY = y + dy * displacement
                    }
                }
                positions[i] = x
                texture[i++] = left + (posX + sampleX) / scale
                positions[i] = y
                texture[i++] = top + (posY + sampleY) / scale
            }
        }
    }
}

class GlassMeshTest {
    private val mesh = GlassMesh()
    private val old = UncachedGlassMesh()
    private fun verify(frame: GlassFrame, expected: GlassMeshUpdate) {
        old.update(frame)
        assertEquals(expected, frame.update(mesh))
        assertArrayEquals(old.positions.map(Float::toRawBits).toIntArray(), mesh.positions.map(Float::toRawBits).toIntArray())
        assertArrayEquals(old.texture.map(Float::toRawBits).toIntArray(), mesh.texture.map(Float::toRawBits).toIntArray())
    }

    @Test
    fun repeatedFrameKeepsArraysAndSkipsCalculations() {
        val positions = mesh.positions
        val texture = mesh.texture
        val frame = GlassFrame()
        verify(frame, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
        repeat(600) { verify(frame, GlassMeshUpdate.NONE) }
        assertSame(positions, mesh.positions)
        assertSame(texture, mesh.texture)
    }

    @Test
    fun everyPlacementAndPositionComponentInvalidatesOnlyTexture() {
        var f = GlassFrame()
        verify(f, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
        for (next in listOf(
            f.copy(left = 22f),
            f.copy(top = -5f),
            f.copy(scale = 0.7f),
            f.copy(x = -102.25f),
            f.copy(y = 500.3f),
        )) {
            verify(next, GlassMeshUpdate.TEXTURE)
            verify(next, GlassMeshUpdate.NONE)
            f = next
        }
        verify(f.copy(x = 0f), GlassMeshUpdate.TEXTURE)
        verify(f.copy(x = -0f), GlassMeshUpdate.TEXTURE)
    }

    @Test
    fun eachGeometryComponentAndDensityChangesRefreshBoth() {
        val start = GlassFrame(radius = 12f, band = 8f)
        verify(start, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
        for (changed in listOf(
            start.copy(width = 200f),
            start.copy(height = 90f),
            start.copy(radius = 15f),
            start.copy(band = 12f),
            GlassFrame(width = 75.25f, height = 100.75f, radius = 37.625f, band = 28f),
            GlassFrame(width = 100.75f, height = 75.25f, radius = 37.625f, band = 28f),
            start.copy(radius = 0f, band = 0f),
        )) {
            verify(changed, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
            verify(changed, GlassMeshUpdate.NONE)
            verify(start, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
        }
    }

    @Test
    fun seededMixedSequenceMatchesOriginalMeshExactly() {
        val random = Random(3819)
        var f = GlassFrame()
        verify(f, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
        repeat(1000) {
            if (it % 17 == 0) {
                val width = random.nextFloat() * 1100f + 1f
                val height = random.nextFloat() * 1600f + 1f
                val radius = random.nextFloat() * minOf(width, height) / 2f
                f = f.copy(width = width, height = height, radius = radius, band = minOf(radius, 14f + random.nextFloat() * 30f))
                verify(f, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
            } else if (it % 3 == 0) {
                verify(f, GlassMeshUpdate.NONE)
            } else {
                f = f.copy(left = random.nextFloat() * 300f, top = random.nextFloat() * 50f, scale = 0.1f + random.nextFloat() * 8f, x = random.nextFloat() * 1440f - 500f, y = random.nextFloat() * 3000f - 800f)
                verify(f, GlassMeshUpdate.TEXTURE)
            }
        }
    }

    @Test
    fun indexOrderIsUnchanged() {
        val expected = mutableListOf<Short>()
        for (row in 0 until 17) for (col in 0 until 17) {
            val top = row * 18 + col
            expected += listOf(top, top + 18, top + 1, top + 1, top + 18, top + 19).map(Int::toShort)
        }
        assertArrayEquals(expected.toShortArray(), GlassMesh.indices)
    }

    @Test
    fun separateLensesNeverShareMutableGeometry() {
        val a = GlassFrame()
        val b = a.copy(width = 600f, height = 180f, radius = 76f, band = 24f, x = 0f)
        verify(a, GlassMeshUpdate.GEOMETRY_AND_TEXTURE)
        val other = GlassMesh()
        assertEquals(GlassMeshUpdate.GEOMETRY_AND_TEXTURE, b.update(other))
        verify(a, GlassMeshUpdate.NONE)
        old.update(b)
        assertArrayEquals(old.positions.map(Float::toRawBits).toIntArray(), other.positions.map(Float::toRawBits).toIntArray())
        assertArrayEquals(old.texture.map(Float::toRawBits).toIntArray(), other.texture.map(Float::toRawBits).toIntArray())
    }
}
