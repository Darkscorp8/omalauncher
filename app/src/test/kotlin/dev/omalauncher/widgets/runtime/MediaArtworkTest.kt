package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MediaArtworkTest {
    private class Bitmap(val pixels: IntArray, var usable: Boolean = true)

    @Test
    fun exactEqualParcelsUseOnePublishedBitmapAndCompareOncePerMetadataRead() {
        var comparisons = 0
        val art = MediaArtwork<String, Bitmap> { a, b -> comparisons++; a.pixels.contentEquals(b.pixels) }
        val first = art.publish("track", Bitmap(intArrayOf(4, 6, 8)))!!
        repeat(719) {
            var cached = Bitmap(intArrayOf(4, 6, 8))
            repeat(5) {
                val published = art.publish("track", cached)!!
                assertSame(first, published)
                cached = published.bitmap
            }
        }
        assertEquals(719, comparisons)
        assertSame(first.bitmap, art.image(first.source))
    }

    @Test
    fun artSerialChangesForDifferentPixelsKeyOrFailedEquality() {
        var fail = false
        val art = MediaArtwork<String, Bitmap> { a, b ->
            check(!fail)
            a.pixels.contentEquals(b.pixels)
        }
        val first = art.publish("track", Bitmap(intArrayOf(5)))!!
        val changed = art.publish("track", Bitmap(intArrayOf(9)))!!
        assertNotEquals(first.source, changed.source)
        assertNull(art.image(first.source))
        val anotherTrack = art.publish("other", changed.bitmap)!!
        assertNotEquals(changed.source, anotherTrack.source)
        fail = true
        val unconfirmed = art.publish("other", Bitmap(intArrayOf(9)))!!
        assertNotEquals(anotherTrack.source, unconfirmed.source)
        assertNull(art.image(anotherTrack.source))
        assertSame(unconfirmed.bitmap, art.image(unconfirmed.source))
    }

    @Test
    fun noArtOrSessionSwitchRemovesOldSourceWithoutRetainingIt() {
        val art = MediaArtwork<String, Bitmap> { a, b -> a.pixels.contentEquals(b.pixels) }
        val first = art.publish("session-a", Bitmap(intArrayOf(5)))!!
        art.invalidateUnless { it == "session-a" }
        assertSame(first.bitmap, art.image(first.source))
        art.invalidateUnless { it == "session-b" }
        assertNull(art.image(first.source))
        val second = art.publish("session-b", first.bitmap)!!
        assertNotEquals(first.source, second.source)
        assertNull(art.publish(null, null))
        assertNull(art.image(second.source))
    }
    @Test
    fun invalidBitmapIsNeverReturnedOrReusedEvenWithEqualKeyAndPixels() {
        var comparisons = 0
        val art = MediaArtwork<String, Bitmap>(usable = { it.usable }) { a, b -> comparisons++; a.pixels.contentEquals(b.pixels) }
        val first = art.publish("track", Bitmap(intArrayOf(5)))!!
        first.bitmap.usable = false
        assertNull(art.image(first.source))
        val next = art.publish("track", Bitmap(intArrayOf(5)))!!
        assertEquals(0, comparisons)
        assertNotEquals(first.source, next.source)
        assertNull(art.publish("track", Bitmap(intArrayOf(5), usable = false)))
        assertNull(art.image(next.source))
    }

}
