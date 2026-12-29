package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class FontReadMetadataTest {
    private class Counted(private val delegate: FontMetadataReader) : FontMetadataReader {
        override val length get() = delegate.length
        var bytes = 0
        var largest = 0
        var reads = 0

        override fun read(offset: Long, buffer: ByteArray, count: Int): Boolean {
            check(offset >= 0 && count >= 0 && offset + count <= length)
            reads++
            bytes += count
            largest = maxOf(largest, count)
            return delegate.read(offset, buffer, count)
        }
    }

    private fun fvar(): ByteArray =
        ByteBuffer.allocate(56)
            .putShort(1).putShort(0).putShort(16).putShort(2).putShort(2).putShort(20).putShort(0).putShort(0)
            .putInt(0x77647468).putInt(75 shl 16).putInt(100 shl 16).putInt(100 shl 16).putShort(0).putShort(0)
            .putInt(0x77676874).putInt(100 shl 16).putInt(400 shl 16).putInt(900 shl 16).putShort(0).putShort(0)
            .array()

    private fun header(offset: Int, tableLength: Int, signature: Int = 0x00010000): ByteArray =
        ByteBuffer.allocate(28).putInt(signature).putShort(1).putShort(0).putShort(0).putShort(0)
            .putInt(0x66766172).putInt(0).putInt(offset).putInt(tableLength).array()

    @Test fun readsSparseFontAtExactSizeLimitWithoutWholeFileAllocation() {
        val file = File.createTempFile("owl-font-metadata", ".ttf")
        try {
            RandomAccessFile(file, "rw").use {
                val metadata = fvar()
                val offset = MAX_WIDGET_FONT_BYTES.toInt() - metadata.size
                it.setLength(MAX_WIDGET_FONT_BYTES)
                it.write(header(offset, metadata.size))
                it.seek(offset.toLong())
                it.write(metadata)
            }
            RandomAccessFile(file, "r").use {
                val reader = Counted(FileFontMetadataReader(it))
                assertEquals(100..900, readFontWeightAxis(reader))
                assertEquals(84, reader.bytes)
                assertEquals(4, reader.reads)
                assertEquals(40, reader.largest)
            }
            assertEquals(100..900, fontWeightAxis(file))
            RandomAccessFile(file, "rw").use { it.setLength(MAX_WIDGET_FONT_BYTES + 1) }
            val failure = assertThrows(IllegalStateException::class.java) { fontWeightAxis(file) }
            assertEquals("is over 8 MB", failure.message)
        } finally {
            file.delete()
        }
    }

    @Test fun scansLargeTableDirectoryInBoundedChunks() {
        val tables = 2000
        val offset = 12 + tables * 16
        val metadata = fvar()
        val data = ByteBuffer.allocate(offset + metadata.size)
        data.putInt(0x4f54544f).putShort(tables.toShort()).putShort(0).putShort(0).putShort(0)
        repeat(tables - 1) { data.putInt(0x74657374).putInt(0).putInt(0).putInt(0) }
        data.putInt(0x66766172).putInt(0).putInt(offset).putInt(metadata.size).put(metadata)
        val reader = Counted(ByteFontMetadataReader(data.array()))
        assertEquals(100..900, readFontWeightAxis(reader))
        assertEquals(12 + tables * 16 + metadata.size, reader.bytes)
        assertEquals(4096, reader.largest)
        assertEquals(11, reader.reads)
    }

    @Test fun refusesMalformedDeclaredRangesAndTruncatedOffsetsWithoutInvalidReads() {
        val valid = header(28, 56) + fvar()
        assertEquals(100..900, weightAxis(valid))
        for (bytes in listOf(
            header(28, 1000) + fvar(),
            header(-1, 56) + fvar(),
            header(28, -1) + fvar(),
            valid.copyOf(27),
            valid.copyOf(50),
            valid.copyOf().also { ByteBuffer.wrap(it).putShort(28 + 4, 2) },
            valid.copyOf().also { ByteBuffer.wrap(it).putShort(28 + 8, 32767) },
            valid.copyOf().also { ByteBuffer.wrap(it).putShort(28 + 10, 19) },
        )) {
            assertNull(readFontWeightAxis(Counted(ByteFontMetadataReader(bytes))))
        }
    }

    @Test fun preservesSupportedSignaturesAndRejectsWebFonts() {
        val metadata = fvar()
        for (magic in listOf(0x00010000, 0x4f54544f, 0x74727565)) {
            assertEquals(100..900, readFontWeightAxis(ByteFontMetadataReader(header(28, metadata.size, magic) + metadata)))
        }
        assertNull(readFontWeightAxis(ByteFontMetadataReader(header(28, metadata.size, 0x74746366) + metadata)))
        for (magic in listOf(0x774f4646, 0x774f4632)) {
            val error = assertThrows(IllegalStateException::class.java) {
                readFontWeightAxis(ByteFontMetadataReader(header(28, metadata.size, magic) + metadata))
            }
            assertTrue(error.message.orEmpty().contains("WOFF"))
        }
        assertThrows(IllegalStateException::class.java) { readFontWeightAxis(ByteFontMetadataReader(byteArrayOf())) }
        assertNull(weightAxis(byteArrayOf()))
    }

    @Test fun realBundledStaticFontMetadataIsSmallAndNoWeightsAreInvented() {
        val directory = File("src/main/res/font").takeIf { it.isDirectory } ?: File("app/src/main/res/font")
        for (name in listOf("nerd_symbols.ttf", "nerd_symbols_pixel.ttf", "noto_symbols.ttf")) {
            val file = File(directory, name)
            assertTrue(file.isFile)
            RandomAccessFile(file, "r").use {
                val reader = Counted(FileFontMetadataReader(it))
                assertNull(readFontWeightAxis(reader))
                assertTrue(reader.bytes < 1024)
                assertTrue(reader.bytes * 100 < file.length())
            }
        }
    }
}
