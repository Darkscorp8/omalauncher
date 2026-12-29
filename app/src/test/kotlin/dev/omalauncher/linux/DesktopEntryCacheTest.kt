package dev.omalauncher.linux

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopEntryCacheTest {
    @get:Rule val dir = TemporaryFolder()

    private val rootfs get() = dir.root
    private val applications get() = File(rootfs, "root/.local/share/applications")
    private val cache = DesktopEntryCache()

    private fun write(path: String, content: String): File =
        File(rootfs, path).also {
            it.parentFile!!.mkdirs()
            it.writeText(content)
        }

    private fun entry(name: String, exec: String = "example") =
        "[Desktop Entry]\nType=Application\nName=$name\nExec=$exec\nIcon=example\nMimeType=text/plain;\n"

    private fun cached(): List<LinuxApp> =
        loadLinuxApps(rootfs, applications, cache).also { assertEquals(loadLinuxApps(rootfs, applications), it) }

    @Test
    fun unchangedEntryRetainsParsedObjectButSameSizedEditWithSameDateIsFound() {
        val file = write("usr/share/applications/example.desktop", entry("First"))
        val first = cached().single()
        assertSame(first, cached().single())
        val oldTime = file.lastModified()
        file.writeText(entry("Other"))
        assertTrue(file.setLastModified(oldTime))
        assertEquals("Other", cached().single().name)
    }

    @Test
    fun overridesHiddenEntriesAndCliInstallRemovalRemainLive() {
        val system = write("usr/share/applications/example.desktop", entry("System"))
        val local = write("root/.local/share/applications/example.desktop", entry("Local"))
        assertEquals("Local", cached().single().name)
        local.appendText("NoDisplay=true\n")
        assertEquals(emptyList<LinuxApp>(), cached())
        local.delete()
        assertEquals("System", cached().single().name)
        val cli = write("usr/bin/lazygit", "")
        assertEquals(setOf("example", "lazygit"), cached().map { it.id }.toSet())
        cli.delete()
        system.delete()
        assertEquals(emptyList<LinuxApp>(), cached())
        write("usr/share/applications/example.desktop", entry("Reinstalled"))
        assertEquals("Reinstalled", cached().single().name)
    }

    @Test
    fun guestSymlinkContentsAreReadAgain() {
        val target = write("usr/lib/example.desktop", entry("First"))
        val link = File(rootfs, "usr/share/applications/example.desktop")
        link.parentFile!!.mkdirs()
        Files.createSymbolicLink(link.toPath(), File("/usr/lib/example.desktop").toPath())
        assertEquals("First", cached().single().name)
        target.writeText(entry("Other"))
        assertEquals("Other", cached().single().name)
        target.delete()
        assertEquals(emptyList<LinuxApp>(), cached())
        write("usr/lib/new.desktop", entry("Replaced"))
        link.delete()
        Files.createSymbolicLink(link.toPath(), File("/usr/lib/new.desktop").toPath())
        assertEquals("Replaced", cached().single().name)
    }

    @Test
    fun decoderAndLineEndingParity() {
        val file = File(rootfs, "example.desktop")
        val inputs =
            listOf(
                entry("Пример").toByteArray(),
                entry("日本語").replace("\n", "\r\n").trimEnd().toByteArray(),
                entry("Other").replace("\n", "\r").toByteArray(),
                entry("Other").replace("Other", "invalid").toByteArray().let { bytes ->
                    bytes[bytes.indexOf('i'.code.toByte())] = 0xff.toByte()
                    bytes
                },
                (entry("Hidden") + "Hidden=true").toByteArray(),
                entry("Invalid", "unterminated \"quote").toByteArray(),
            )
        for (input in inputs) {
            file.writeBytes(input)
            val expected = parseDesktopEntry(file, "example")
            assertEquals(expected, cache.parse(file, "example"))
            assertEquals(expected, cache.parse(file, "example"))
        }
    }

    @Test
    fun oversizedCatalogsKeepTheirAlreadyAdmittedEntriesAndOversizeFilesStillUseStreamingParser() {
        val small = DesktopEntryCache(maxEntries = 2, maxBytes = 300, maxEntryBytes = 150)
        val one = write("one.desktop", entry("One"))
        val two = write("two.desktop", entry("Two"))
        val three = write("three.desktop", entry("Three"))
        val first = small.parse(one, "one")
        val second = small.parse(two, "two")
        assertSame(first, small.parse(one, "one"))
        repeat(20) {
            small.parse(three, "three")
            assertSame(first, small.parse(one, "one"))
            assertSame(second, small.parse(two, "two"))
        }
        small.retain(setOf("one", "three"))
        val third = small.parse(three, "three")
        assertSame(third, small.parse(three, "three"))
        val large = write("large.desktop", entry("Large") + "#".repeat(400))
        assertEquals(parseDesktopEntry(large, "large"), small.parse(large, "large"))
        assertNotSame(small.parse(large, "large"), small.parse(large, "large"))
        small.retain(emptySet())
        assertNotSame(first, small.parse(one, "one"))
        val after = small.parse(one, "one")
        small.clear()
        assertNotSame(after, small.parse(one, "one"))
        one.writeText("not a desktop entry")
        assertNull(small.parse(one, "one"))
        one.writeText(entry("Repaired"))
        assertEquals("Repaired", small.parse(one, "one")?.name)
    }
}
