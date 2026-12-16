package dev.omalauncher.widgets.runtime

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.graphics.Dimensions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSizingTest {
    private val big = Dimensions(4000, 3000)

    @Test
    fun aViewWithoutASizeDecodesAtTheLegacySize() {
        assertEquals(IntSize(540, 540), ImageSizing.needed("file:/x.png", IntSize.Zero))
        assertEquals(IntSize(540, 540), ImageSizing.needed("https://h/x.png", IntSize(0, 200)))
        assertEquals(IntSize(Int.MAX_VALUE, Int.MAX_VALUE), ImageSizing.needed("asset:x.png", IntSize.Zero))
    }

    @Test
    fun aViewWithASizeDecodesAtThatSize() {
        assertEquals(IntSize(120, 80), ImageSizing.needed("file:/x.png", IntSize(120, 80)))
    }

    @Test
    fun sampleIsTheLargestPowerOfTwoThatKeepsTheBoxCovered() {
        assertEquals(4, ImageSizing.sample(big, IntSize(540, 540)))
        assertEquals(1, ImageSizing.sample(big, IntSize(Int.MAX_VALUE, Int.MAX_VALUE)))
        assertEquals(8, ImageSizing.sample(big, IntSize(400, 300)))
    }

    @Test
    fun aTargetCoversANeedOfTheSameOrSmallerBox() {
        val target = IntSize(300, 200)
        assertTrue(ImageSizing.covers(target, IntSize(300, 200)))
        assertTrue(ImageSizing.covers(target, IntSize(10, 10)))
        assertFalse(ImageSizing.covers(target, IntSize(301, 10)))
        assertFalse(ImageSizing.covers(null, IntSize(10, 10)))
    }

    @Test
    fun aUnionKeepsTheLargerSideOfEachAxis() {
        assertEquals(IntSize(300, 500), ImageSizing.union(IntSize(300, 200), IntSize(120, 500)))
        assertEquals(IntSize(120, 500), ImageSizing.union(null, IntSize(120, 500)))
    }

    @Test
    fun intrinsicSizeIsTheLegacyOneWhateverTheBox() {
        assertEquals(Size(1000f, 750f), ImageSizing.intrinsic(big, "file:/x.png"))
        assertEquals(Size(4000f, 3000f), ImageSizing.intrinsic(big, "asset:x.png"))
        assertEquals(Size(1000f, 750f), ImageSizing.intrinsic(big, "https://h/x.png"))
    }

    @Test
    fun identityFollowsTheBytesNotTheName() {
        val a = ImageSizing.contentIdentity("one".toByteArray())
        assertEquals(a, ImageSizing.contentIdentity("one".toByteArray()))
        assertNotEquals(a, ImageSizing.contentIdentity("two".toByteArray()))
        assertTrue(a.startsWith("sha256:"))
    }
}
