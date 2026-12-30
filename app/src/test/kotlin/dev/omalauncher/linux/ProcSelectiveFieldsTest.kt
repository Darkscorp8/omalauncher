package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

class ProcSelectiveFieldsTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private fun oldStat(text: String): ProcStat? {
        val fields = text.substringAfterLast(')').trim().split(' ')
        val ppid = fields.getOrNull(1)?.toIntOrNull() ?: return null
        val utime = fields.getOrNull(11)?.toLongOrNull()
        val stime = fields.getOrNull(12)?.toLongOrNull()
        return ProcStat(
            ppid = ppid,
            state = fields[0],
            comm = text.substringAfter('(').substringBeforeLast(')'),
            startTimeTicks = fields.getOrNull(19)?.toLongOrNull(),
            cpuTicks = if (utime != null && stime != null) utime + stime else null,
        )
    }

    private val whitespace = Regex("\\s+")

    private fun oldStatus(text: String): ProcStatus {
        val lines = text.reader().buffered().readLines()
        fun value(key: String) =
            lines.firstOrNull { it.startsWith(key) }?.removePrefix(key)?.trim()?.split(whitespace)?.firstOrNull()
        return ProcStatus(value("Uid:")?.toIntOrNull(), value("TracerPid:")?.toIntOrNull(), value("VmRSS:")?.toLongOrNull())
    }

    @Test
    fun statMatchesFullSplitAcrossMalformedAndLongInputs() {
        val random = Random(914677L)
        val tokens = listOf(
            "", "S", "R", "Z", "1", "-2", "+3", "0004", "2147483647", "2147483648", "-2147483649",
            "9223372036854775807", "9223372036854775808", "-9223372036854775808", "-9223372036854775809",
            "١٢٣", "１２３", "1\t2", "2\r3", "4\n5", "6\u00a07", "8\u20039", "NaN", "-", "\u0000", "😺",
        )
        val prefixes = listOf("", "123 (name)", "123 (name with spaces)", "123 (a)b(c))", "123 (unfinished", "123 )", "(\n)(", "name ) tail")
        val trims = listOf("", " ", "\t", "\r\n", "\u000b", "\u001c", "\u00a0", "\u1680", "\u2000", "\u2003", "\u2028", "\u202f", "\u205f", "\u3000", "\ufeff")
        repeat(20_000) { sample ->
            val fields = MutableList(random.nextInt(60)) { tokens[random.nextInt(tokens.size)] }
            if (fields.size > 1 && random.nextInt(4) != 0) {
                fields[0] = listOf("S", "R", "😺", "S\tZ")[random.nextInt(4)]
                fields[1] = listOf("0", "1", "-2", "١٢٣", "+7", "2147483647")[random.nextInt(6)]
            }
            val text = prefixes[random.nextInt(prefixes.size)] + trims[random.nextInt(trims.size)] +
                fields.joinToString(" ") + trims[random.nextInt(trims.size)]
            assertEquals("sample $sample", oldStat(text), ProcFs.parseStat(text))
        }
        val text = "123 (weird ) name) S 1 2 3 4 0 0 0 0 0 0 9223372036854775807 1 0 0 0 0 0 0 -5 " +
            "tail ".repeat(40_000)
        assertEquals(oldStat(text), ProcFs.parseStat(text))
        assertEquals(Long.MIN_VALUE, ProcFs.parseStat(text)?.cpuTicks)
        assertEquals(-5L, ProcFs.parseStat(text)?.startTimeTicks)
        assertNull(ProcFs.parseStat("100 (name) S  1"))
    }

    @Test
    fun statusMatchesRegexTrimForEveryBmpSeparatorAndRepeatedFields() {
        for (code in 0..65535) {
            val separator = code.toChar()
            val text = "Uid:$separator" + "123" + separator + "456\r\n" +
                "TracerPid: 9\rVmRSS: 12$separator" + "kB\nUid: 999"
            assertEquals("separator $code", oldStatus(text), ProcFs.parseStatus(text))
        }
        val text = "Uid: " + "12 ".repeat(50_000) + "\r\nTracerPid: \u00a0١٢٣\u00a0\rVmRSS: 42 kB\nUid: 999"
        assertEquals(oldStatus(text), ProcFs.parseStatus(text))
        assertEquals(ProcStatus(12, 123, 42L), ProcFs.parseStatus(text))
    }

    @Test
    fun fileReadsAndFullStatFieldsKeepExactBehavior() {
        val dir = tmp.newFolder()
        assertNull(ProcFs.stat(dir))
        assertNull(ProcFs.statFields(dir))
        val file = File(dir, "stat")
        val samples = listOf(
            "100 (my ) name) S 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20",
            "100 (name) S  1",
            "100 (name)\u00a0S 1  3\t4\r\n",
            "invalid ) extra(",
            "",
        )
        for (text in samples) {
            file.writeText(text)
            assertEquals(oldStat(text), ProcFs.stat(dir))
            assertEquals(text.substringAfterLast(')').trim().split(' '), ProcFs.statFields(dir))
        }
        file.writeBytes("100 (".toByteArray() + byteArrayOf(0xc3.toByte(), 0x28) + ") S 1 2".toByteArray())
        val decoded = file.readText()
        assertEquals(oldStat(decoded), ProcFs.stat(dir))
        assertEquals(decoded.substringAfterLast(')').trim().split(' '), ProcFs.statFields(dir))
        file.delete()
        file.mkdir()
        assertNull(ProcFs.stat(dir))
        assertNull(ProcFs.statFields(dir))
    }
}
