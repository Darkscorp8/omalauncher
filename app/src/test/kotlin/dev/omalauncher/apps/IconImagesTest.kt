package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IconImagesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(16)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(16)
    private val webp = "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBP".toByteArray() + ByteArray(16)

    @Test fun recognisesThePngJpegAndWebpSignatures() {
        assertEquals(IconImages.Format.PNG, IconImages.formatOf(png))
        assertEquals(IconImages.Format.JPEG, IconImages.formatOf(jpeg))
        assertEquals(IconImages.Format.WEBP, IconImages.formatOf(webp))
    }

    @Test fun refusesWhatIsNoImage() {
        assertNull(IconImages.formatOf("GIF89a".toByteArray() + ByteArray(16)))
        assertNull(IconImages.formatOf("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray()))
        assertNull(IconImages.formatOf(byteArrayOf(0x89.toByte(), 0x50)))
        assertNull(IconImages.formatOf(ByteArray(0)))
        assertNull(IconImages.formatOf("RIFF".toByteArray() + ByteArray(8) + "WAVE".toByteArray()))
    }

    @Test fun storedNamesAreTheOnesTheLauncherWrites() {
        val name = IconImages.newStoredName()
        assertTrue(IconImages.isStoredName(name))
        assertFalse(IconImages.isStoredName("../x.png"))
        assertFalse(IconImages.isStoredName("0123456789ABCDEF0123456789ABCDEF.png"))
        assertFalse(IconImages.isStoredName("0123456789abcdef0123456789abcdef.jpg"))
        assertFalse(IconImages.isStoredName("0123456789abcdef0123456789abcdef.png.png"))
    }

    @Test fun storeRefusesAFileOverTheLimitWithoutDecodingIt() {
        val big = png + ByteArray(IconImages.MAX_BYTES)
        assertNull(IconImages.store(tmp.newFolder("images"), big))
        assertTrue(tmp.root.resolve("images").listFiles().orEmpty().isEmpty())
    }

    @Test fun storeRefusesBytesThatAreNoImage() {
        assertNull(IconImages.store(tmp.newFolder("images2"), "hello".toByteArray()))
        assertTrue(tmp.root.resolve("images2").listFiles().orEmpty().isEmpty())
    }
}
