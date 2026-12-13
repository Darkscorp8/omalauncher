package dev.omalauncher.wayland

import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDateTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipboardImagesTest {
    @get:Rule val folder = TemporaryFolder()

    private val time = LocalDateTime.of(2026, 12, 13, 22, 21, 53, 7_000_000)

    @Test fun thePngOfAnOfferWinsOverItsJpeg() {
        assertEquals("image/png", ClipboardImages.pick(listOf("image/jpeg", "text/plain", "image/png")))
        assertEquals("image/webp", ClipboardImages.pick(setOf("image/webp")))
    }

    @Test fun anOfferWithoutAnImageTypeHasNoImage() {
        assertNull(ClipboardImages.pick(listOf("text/plain;charset=utf-8", "image/gif", "image/bmp")))
    }

    @Test fun theFileNameCarriesTheExtensionAndroidTypesItBy() {
        assertEquals("clip-20261213-222153-007.png", ClipboardImages.fileName("image/png", time))
        assertEquals("clip-20261213-222153-007.jpg", ClipboardImages.fileName("image/jpeg", time))
        assertNull(ClipboardImages.fileName("image/gif", time))
    }

    @Test fun aCopiedImageIsKeptAsTheOnlyFile() {
        val store = ClipboardImageStore(folder.root, maxBytes = 64)
        val first = store.store(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "image/png", time)!!
        val second = store.store(ByteArrayInputStream(byteArrayOf(4, 5)), "image/jpeg", time.plusSeconds(1))!!
        assertArrayEquals(byteArrayOf(4, 5), second.readBytes())
        assertFalse(first.exists())
        assertEquals(listOf(second.name), folder.root.list()!!.toList())
    }

    @Test fun anImageOverTheLimitIsNotKeptAndTheLastCopyStays() {
        val store = ClipboardImageStore(folder.root, maxBytes = 4)
        val kept = store.store(ByteArrayInputStream(byteArrayOf(1, 2)), "image/png", time)!!
        assertNull(store.store(ByteArrayInputStream(ByteArray(5)), "image/png", time.plusSeconds(1)))
        assertEquals(listOf(kept.name), folder.root.list()!!.toList())
        assertTrue(kept.exists())
    }

    @Test fun aTypeNobodyCanPasteIsNotStored() {
        val store = ClipboardImageStore(folder.root)
        assertNull(store.store(ByteArrayInputStream(byteArrayOf(1)), "image/gif", time))
        assertEquals(emptyList<File>(), folder.root.listFiles()!!.toList())
    }

    @Test fun theStoreCreatesItsFolder() {
        val dir = File(folder.root, "clipboard")
        val file = ClipboardImageStore(dir).store(ByteArrayInputStream(byteArrayOf(9)), "image/webp", time)!!
        assertEquals(dir, file.parentFile)
        assertTrue(file.exists())
    }
}
