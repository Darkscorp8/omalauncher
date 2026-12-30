package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.Reader
import java.util.Random

class ProcReadBufferTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private val bufferSizes = listOf(256, 2048)

    @Test
    fun malformedUtf8AndBufferBoundariesMatchTheStandardTextReader() {
        val file = tmp.newFile()
        val random = Random(39210L)
        val lengths = listOf(0, 1, 2, 255, 256, 257, 2047, 2048, 2049, 8191, 8192, 8193, 16385)
        for (length in lengths) {
            repeat(12) {
                val bytes = ByteArray(length).also(random::nextBytes)
                file.writeBytes(bytes)
                val expected = file.readText()
                for (size in bufferSizes) assertEquals(expected, file.reader().use { it.readProcText(size) })
            }
        }

        for (size in bufferSizes) {
            val text = "a".repeat(size - 1) + "😺\r\n\r" + "中".repeat(size + 1) + "\u0000\n" + "é".repeat(16_000)
            file.writeText(text)
            assertEquals(file.readText(), file.reader().use { it.readProcText(size) })
        }
    }

    @Test
    fun shortReadsAndErrorsKeepTheOriginalReaderContract() {
        val text = ("a😺\r\n中\u0000" + "b".repeat(20)).repeat(400)
        for (chunk in listOf(1, 2, 7, 255, 256, 1023, 2048, 4096)) {
            for (size in bufferSizes) {
                assertEquals(ChunkReader(text, chunk).readText(), ChunkReader(text, chunk).readProcText(size))
                for (failAt in listOf(0, 1, 256, 2048, 8193)) {
                    val expected = runCatching { ChunkReader(text, chunk, failAt).readText() }.exceptionOrNull()
                    val actual = runCatching { ChunkReader(text, chunk, failAt).readProcText(size) }.exceptionOrNull()
                    assertEquals(IOException::class.java, expected?.javaClass)
                    assertEquals(expected?.javaClass, actual?.javaClass)
                    assertEquals(expected?.message, actual?.message)
                }
            }
        }
    }

    @Test
    fun fullLongStatusAndStatKeepAllFieldsAndMissingReadBehavior() {
        val dir = tmp.newFolder()
        assertNull(ProcFs.status(dir))
        assertNull(ProcFs.stat(dir))
        val status = File(dir, "status")
        val stat = File(dir, "stat")
        val longStatus = "Name:\t" + "中".repeat(10_000) + "\r\n" +
            "Uid:\t1000 1000 1000 1000\rTracerPid:\t7\n" +
            "Extra:\t" + "x".repeat(32_000) + "\nVmRSS:\t42 kB\r\n"
        status.writeText(longStatus)
        assertEquals(ProcStatus(1000, 7, 42L), ProcFs.status(dir))
        val comm = "prefix ) 😺 " + "x".repeat(400)
        val tailFields = "S 1 2 3 4 0 0 0 0 0 0 5 7 0 0 0 0 0 0 23 8 9"
        stat.writeText("100 ($comm) $tailFields\n")
        assertEquals(ProcStat(1, "S", comm, 23L, 12L), ProcFs.stat(dir))
        assertEquals(tailFields.split(' '), ProcFs.statFields(dir))
        status.delete()
        stat.delete()
        status.mkdir()
        stat.mkdir()
        assertNull(ProcFs.status(dir))
        assertNull(ProcFs.stat(dir))
        assertNull(ProcFs.statFields(dir))
    }

    private class ChunkReader(
        private val text: String,
        private val chunk: Int,
        private val failAt: Int? = null,
    ) : Reader() {
        private var pos = 0

        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (failAt != null && pos >= failAt) throw IOException("read failed at $failAt")
            if (pos == text.length) return -1
            val count = minOf(chunk, len, text.length - pos, (failAt ?: text.length) - pos)
            if (count <= 0) fail("invalid test read")
            text.toCharArray(cbuf, off, pos, pos + count)
            pos += count
            return count
        }

        override fun close() = Unit
    }
}
