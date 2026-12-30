package dev.omalauncher.ui.home

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

internal class UncachedCurlMesh {
    fun texture(wide: Float, high: Float, out: FloatArray) {
        var k = 0
        for (row in 0..30) for (column in 0..56) {
            out[k++] = column.toFloat() / 56 * wide
            out[k++] = row.toFloat() / 30 * high
        }
    }

    fun triangles(folds: IntArray, back: Boolean, out: ShortArray): Int {
        var count = 0
        for (row in 0 until 30) {
            val upper = folds[row]
            val lower = folds[row + 1]
            val columns = if (back) maxOf(0, minOf(upper, lower) - 1) until 56 else 0 until maxOf(upper, lower)
            for (column in columns) {
                val topLeft = row * 57 + column
                val bottomLeft = topLeft + 57
                out[count++] = topLeft.toShort()
                out[count++] = bottomLeft.toShort()
                out[count++] = (topLeft + 1).toShort()
                out[count++] = (topLeft + 1).toShort()
                out[count++] = bottomLeft.toShort()
                out[count++] = (bottomLeft + 1).toShort()
            }
        }
        return count
    }
}

class CurlMeshTest {
    private val previous = UncachedCurlMesh()

    private fun checkBits(old: FloatArray, current: FloatArray) {
        assertEquals(old.size, current.size)
        for (i in old.indices) {
            val a = old[i].toRawBits()
            val b = current[i].toRawBits()
            if (a != b) assertEquals("component $i", a, b)
        }
    }

    @Test
    fun textureGridReusedOnlyForExactDimensions() {
        val mesh = CurlMesh()
        val old = FloatArray((MESH_COLUMNS + 1) * (MESH_ROWS + 1) * 2)
        val coordinates = mesh.texture
        for ((wide, high) in listOf(1000f to 1700f, 500f to 1700f, 1098.25f to 1800.5f, 1098.25f to 1800f, 0f to 4f, -0f to 4f)) {
            assertTrue(mesh.updateTexture(wide, high))
            previous.texture(wide, high, old)
            checkBits(old, mesh.texture)
            assertFalse(mesh.updateTexture(wide, high))
            checkBits(old, mesh.texture)
        }
        assertSame(coordinates, mesh.texture)
    }

    @Test
    fun cachedFrontAndBackIndicesMatchEveryTriangleAndRetainIndependentBuffers() {
        val mesh = CurlMesh()
        val before = ShortArray(MESH_COLUMNS * MESH_ROWS * 6)
        val random = Random(38)
        val folds = listOf(
            IntArray(MESH_ROWS + 1),
            IntArray(MESH_ROWS + 1) { MESH_COLUMNS },
            IntArray(MESH_ROWS + 1) { it },
        ) + List(200) { IntArray(MESH_ROWS + 1) { random.nextInt(MESH_COLUMNS + 1) } }
        val front = mesh.front.triangles
        val back = mesh.back.triangles
        assertNotSame(front, back)
        for (fold in folds) {
            val frontChanged = mesh.front.update(fold)
            val backChanged = mesh.back.update(fold)
            assertTrue(frontChanged)
            assertTrue(backChanged)
            val count = previous.triangles(fold, false, before)
            assertEquals(count, mesh.front.count)
            assertArrayEquals(before.copyOf(count), mesh.front.triangles.copyOf(count))
            val backCount = previous.triangles(fold, true, before)
            assertEquals(backCount, mesh.back.count)
            assertArrayEquals(before.copyOf(backCount), mesh.back.triangles.copyOf(backCount))
            assertFalse(mesh.front.update(fold.copyOf()))
            assertFalse(mesh.back.update(fold.copyOf()))
        }
        assertSame(front, mesh.front.triangles)
        assertSame(back, mesh.back.triangles)
    }

    @Test
    fun mutatingCallerFoldArrayInvalidatesBothIndependentSides() {
        val mesh = CurlMesh()
        val fold = IntArray(MESH_ROWS + 1) { 30 }
        assertTrue(mesh.front.update(fold))
        assertTrue(mesh.back.update(fold))
        fold[1] = 31
        assertTrue(mesh.front.update(fold))
        assertTrue(mesh.back.update(fold))
        val before = ShortArray(MESH_COLUMNS * MESH_ROWS * 6)
        val frontCount = previous.triangles(fold, false, before)
        assertArrayEquals(before.copyOf(frontCount), mesh.front.triangles.copyOf(mesh.front.count))
        val backCount = previous.triangles(fold, true, before)
        assertArrayEquals(before.copyOf(backCount), mesh.back.triangles.copyOf(mesh.back.count))
    }
}
