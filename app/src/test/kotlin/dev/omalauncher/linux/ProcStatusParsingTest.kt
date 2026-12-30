package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

private val oldStatusWhitespace = Regex("\\s+")

internal fun oldStatusFields(lines: List<String>): ProcStatus {
    fun value(key: String) = lines.firstOrNull { it.startsWith(key) }?.removePrefix(key)?.trim()?.split(oldStatusWhitespace)?.firstOrNull()
    return ProcStatus(
        uid = value("Uid:")?.toIntOrNull(),
        tracerPid = value("TracerPid:")?.toIntOrNull(),
        rssKb = value("VmRSS:")?.toLongOrNull(),
    )
}

internal fun oldProcStatus(dir: File): ProcStatus? =
    runCatching { File(dir, "status").readLines() }.getOrNull()?.let(::oldStatusFields)

class ProcStatusParsingTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    @Test
    fun malformedFirstOccurrenceCannotBeReplacedByASecondUidOrTracer() {
        val text = "Uid:\tbad 123\r\nUid: 1000 1000\rTracerPid: -\nTracerPid: 17\nVmRSS: 9223372036854775808 kB\rVmRSS: 99 kB"
        assertEquals(ProcStatus(null, null, null), ProcFs.parseStatus(text))
        assertEquals(oldStatusFields(text.reader().buffered().readLines()), ProcFs.parseStatus(text))
        assertEquals(ProcStatus(1000, 8, 50), ProcFs.parseStatus("Uid:\t1000 1000 1000 1000\rVmRSS:\t50 kB\r\nTracerPid: 8"))
    }

    @Test
    fun randomizedMalformedAndDuplicateFieldsMatchTheOldLineReader() {
        val random = Random(6517L)
        val prefixes = listOf("Uid:", "TracerPid:", "VmRSS:", " Uid:", "TracerPid", "uid:", "VmRSS", "Name:", "", "\uFEFFUid:", "CapEff:")
        val values = listOf("", " ", "\t", "0", "-1", "+99", "2147483647", "2147483648", "-2147483649", "9223372036854775807", "9223372036854775808", "1000\t1000", "123 456", "\u00a0123\u00a0", "\u2003123", "\u2003123\u2003kB", "١٢٣", "１２３", "1\u000B23", "2\u000Ckb", "bad", "-")
        val separators = listOf("\r", "\n", "\r\n", "\n\r", "\r\r\n")
        repeat(10_000) { sample ->
            val text = buildString {
                repeat(random.nextInt(80)) {
                    append(prefixes[random.nextInt(prefixes.size)])
                    append(values[random.nextInt(values.size)])
                    if (random.nextBoolean()) append(values[random.nextInt(values.size)])
                    append(separators[random.nextInt(separators.size)])
                }
                if (random.nextBoolean()) append(prefixes[random.nextInt(prefixes.size)]).append(values[random.nextInt(values.size)])
            }
            assertEquals("sample $sample", oldStatusFields(text.reader().buffered().readLines()), ProcFs.parseStatus(text))
        }
    }

    @Test
    fun actualFileReadKeepsEmptyMissingUnreadableAndInvalidUtf8Behavior() {
        val dir = tmp.newFolder()
        assertNull(ProcFs.status(dir))
        assertEquals(oldProcStatus(dir), ProcFs.status(dir))
        val file = File(dir, "status")
        file.writeText("")
        assertEquals(ProcStatus(null, null, null), ProcFs.status(dir))
        val invalid = listOf(
            "Uid:".toByteArray() + byteArrayOf(0xc3.toByte(), 0x28) + "42\nTracerPid: 9\nVmRSS: 3\n".toByteArray(),
            "Uid: 1000\nTracerPid: 2\nVmRSS: 4\n".toByteArray() + byteArrayOf(0xf0.toByte(), 0x80.toByte()),
            byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + "Uid: 1\r\nUid: 2\rTracerPid: 3".toByteArray(),
        )
        for (bytes in invalid) {
            file.writeBytes(bytes)
            assertEquals(oldProcStatus(dir), ProcFs.status(dir))
        }
        file.delete()
        file.mkdir()
        assertEquals(oldProcStatus(dir), ProcFs.status(dir))
    }
}
