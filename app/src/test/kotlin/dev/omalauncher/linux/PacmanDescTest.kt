package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.StringReader
import kotlin.random.Random

class PacmanDescTest {
    @get:Rule val dir = TemporaryFolder()

    private fun oracle(lines: List<String>): Map<String, String> {
        val fields = HashMap<String, String>()
        for (i in lines.indices) {
            val key = lines[i]
            if (key.length > 2 && key.startsWith('%') && key.endsWith('%')) fields[key.trim('%')] = lines.getOrNull(i + 1).orEmpty()
        }
        return fields
    }

    private val selected = setOf("NAME", "VERSION", "DESC", "INSTALLDATE", "REASON")

    @Test
    fun selectedFieldsMatchForMalformedHeadersAndAllLineEndings() {
        val random = Random(4826)
        val tokens = listOf("", "a", " ", "%%", "%%%", "%NAME%", "%%NAME%%", "%VERSION%", "%DESC%", "%INSTALLDATE%", "%REASON%", "%UNKNOWN%", "% NAME %", "%NAME", "NAME%", "4", "1", "-3", "Ω 📦", "\u0000", "9223372036854775808")
        repeat(5000) {
            val size = random.nextInt(50)
            val text = buildString {
                repeat(size) { index ->
                    append(tokens.random(random))
                    if (index < size - 1 || random.nextBoolean()) append(listOf("\r", "\n", "\r\n").random(random))
                }
            }
            val expected = oracle(text.reader().buffered().readLines()).filterKeys { it in selected }
            val got = text.reader().buffered().use(Pacman.Companion::parseDesc)
            assertEquals(expected, got)
        }
    }

    @Test
    fun fullReadFailureAfterSelectedFieldsStillThrows() {
        val reader = object : BufferedReader(StringReader("")) {
            private val lines = listOf("%NAME%", "pkg", "%DESC%", "description", "%UNKNOWN%", "discarded")
            private var index = 0
            override fun readLine(): String? = if (index < lines.size) lines[index++] else throw IOException("late read failure")
        }
        assertThrows(IOException::class.java) { reader.use(Pacman.Companion::parseDesc) }
    }

    private fun expectedInstalled(local: File): List<Package> =
        local.listFiles().orEmpty()
            .mapNotNull { runCatching { oracle(File(it, "desc").readLines()) }.getOrNull() }
            .sortedByDescending { it["INSTALLDATE"]?.toLongOrNull() ?: 0 }
            .distinctBy { it["NAME"] }
            .mapNotNull {
                if (it["REASON"] == "1") return@mapNotNull null
                val name = it["NAME"] ?: return@mapNotNull null
                Package(name, it["VERSION"].orEmpty(), it["DESC"].orEmpty(), null, true)
            }.sortedBy { it.name }

    @Test
    fun actualDirectoryScanPreservesOrderingDedupAndBadFiles() {
        val local = dir.newFolder("local")
        fun entry(name: String, text: String?) {
            val e = File(local, name).apply { mkdirs() }
            if (text != null) File(e, "desc").writeText(text)
        }
        fun desc(name: String, version: String, date: String, reason: String = "0") =
            "%NAME%\n$name\n%VERSION%\n$version\n%INSTALLDATE%\n$date\n%REASON%\n$reason\n%DESC%\nabout $name\n"
        entry("a-old", desc("a", "1", "100"))
        entry("a-new-dep", desc("a", "2", "200", "1"))
        entry("b-old-dep", desc("b", "1", "-1", "1"))
        entry("b-new", desc("b", "2", "not-date"))
        entry("c-tie-first", desc("c", "1", "10"))
        entry("c-tie-second", desc("c", "2", "10"))
        entry("empty-name", "%NAME%\r\n\r\n%DESC%\r\ntext\r\n")
        entry("header-value", "%NAME%\n%VERSION%\nvalue\n%DESC%")
        entry("duplicate", "%%NAME%%\nold\r%NAME%\rnew\r%REASON%\r1\r%REASON%\r0\r")
        entry("missing", null)
        entry("directory-desc", null)
        File(local, "directory-desc/desc").mkdir()
        File(local, "ALPM_DB_VERSION").writeText("9")
        entry("malformed-utf8", null)
        File(local, "malformed-utf8/desc").writeBytes("%NAME%\nz\n%DESC%\n".toByteArray() + byteArrayOf(0xc3.toByte(), 0x28))
        entry("no-name", "%DESC%\nunused")
        entry("eof", "%NAME%")
        assertEquals(expectedInstalled(local), Pacman.installedIn(local))
        assertEquals(listOf("b", "c", "new", "z", "%VERSION%", "").sorted(), Pacman.installedIn(local).map { it.name }.sorted())
        assertEquals(expectedInstalled(File(local, "absent")), Pacman.installedIn(File(local, "absent")))
    }

    @Test
    fun filesAreReadAgainAndNoStaleMetadataAfterReplacement() {
        val local = dir.newFolder("local")
        val desc = File(File(local, "pkg").apply { mkdirs() }, "desc")
        desc.writeText("%NAME%\nx\n%VERSION%\na\n")
        assertEquals("a", Pacman.installedIn(local).single().version)
        val stamp = desc.lastModified()
        desc.writeText("%NAME%\nx\n%VERSION%\nb\n")
        desc.setLastModified(stamp)
        assertEquals("b", Pacman.installedIn(local).single().version)
        desc.delete()
        assertEquals(emptyList<Package>(), Pacman.installedIn(local))
    }
}
