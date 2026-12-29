package dev.omalauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TextureCacheTest {
    private data class Raster(val bytes: Long)
    private data class Shader(val raster: Raster, val unit: Boolean)
    private val tile = 256L * 256 * 4
    private var made = 0
    private var shaders = 0

    private fun cache(entries: Int = 64, bytes: Long = 8L * 1024 * 1024) =
        TextureCache<Raster, Shader>(entries, bytes, { it.bytes }) { raster, unit ->
            shaders++
            Shader(raster, unit)
        }

    private fun TextureCache<Raster, Shader>.resolve(key: Any, unit: Boolean = false, bytes: Long = tile) =
        checkNotNull(resolve(key, unit) { made++; Raster(bytes) })

    @Test fun repeatedDrawsAndBothCoordinateModesReuseOneRaster() {
        val cache = cache()
        val art = Any()
        val native = cache.resolve(art)
        val normalized = cache.resolve(art, true)
        assertSame(native.raster, normalized.raster)
        assertNotSame(native.shader, normalized.shader)
        assertEquals(false, native.shader.unit)
        assertEquals(true, normalized.shader.unit)
        repeat(10_000) {
            assertSame(native, cache.resolve(art))
            assertSame(normalized, cache.resolve(art, true))
        }
        assertEquals(1, made)
        assertEquals(2, shaders)
        assertEquals(tile, cache.bytes())
    }

    @Test fun equalButReplacedArtHasIndependentRaster() {
        val cache = cache()
        val a = String(charArrayOf('a'))
        val b = String(charArrayOf('a'))
        assertEquals(a, b)
        assertNotSame(a, b)
        assertNotSame(cache.resolve(a).raster, cache.resolve(b).raster)
        assertEquals(2, made)
    }

    @Test fun byteCapAndLruDoNotClearOnHitAtCapacity() {
        val cache = cache(bytes = tile * 2)
        val a = Any()
        val b = Any()
        val c = Any()
        val first = cache.resolve(a)
        val oldB = cache.resolve(b)
        repeat(10) { assertSame(first, cache.resolve(a)) }
        cache.resolve(c)
        assertSame(first, cache.resolve(a))
        assertNotSame(oldB, cache.resolve(b))
        assertEquals(4, made)
        assertEquals(2, cache.entries())
        assertEquals(tile * 2, cache.bytes())
    }

    @Test fun entryCapAndPressureRemoveOnlyNeededEntries() {
        val cache = cache(entries = 2)
        val a = Any()
        val b = Any()
        val c = Any()
        cache.resolve(a)
        val keep = cache.resolve(b)
        cache.resolve(c)
        assertSame(keep, cache.resolve(b))
        assertEquals(tile, cache.reclaim(tile))
        assertSame(keep, cache.resolve(b))
        assertEquals(tile, cache.reclaim(0L, aggressive = true))
        assertEquals(0, cache.entries())
        assertEquals(0L, cache.bytes())
        val next = cache.resolve(b)
        assertNotSame(keep, next)
        assertSame(keep.raster, keep.shader.raster)
    }

    @Test fun oversizedAndFailedProducersDoNotDisplaceKeptTextures() {
        val cache = cache(bytes = tile)
        val hot = Any()
        val keep = cache.resolve(hot)
        val large = Any()
        assertNotSame(cache.resolve(large, bytes = tile + 1), cache.resolve(large, bytes = tile + 1))
        val missing = Any()
        assertNull(cache.resolve(missing, false) { null })
        assertSame(keep, cache.resolve(hot))
        assertEquals(tile, cache.bytes())
        val recovered = cache.resolve(missing)
        assertSame(recovered, cache.resolve(missing))
        assertEquals(1, cache.entries())
    }

    @Test fun realisticRepeatedTextureWorkloadAndChurnStayBounded() {
        val cache = cache()
        val art = List(24) { Any() }
        repeat(600) {
            for (key in art) cache.resolve(key, it % 2 == 0)
        }
        assertEquals(24, made)
        assertEquals(48, shaders)
        assertEquals(24 * tile, cache.bytes())
        repeat(500) {
            cache.resolve(Any())
            assertTrue(cache.bytes() <= 8L * 1024 * 1024)
            assertTrue(cache.entries() <= 32)
        }
    }
}
