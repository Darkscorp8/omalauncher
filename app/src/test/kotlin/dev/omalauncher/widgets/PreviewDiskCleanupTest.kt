package dev.omalauncher.widgets

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewDiskCleanupTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun onlyDeletesObsoleteGeneratedPreviews() {
        val source = tmp.newFolder("widgets")
        val dir = File(source, ".preview").apply { mkdir() }
        val suffixes = listOf(".png", ".screen.png", ".later.png")
        for (name in listOf("live.owl", "busy.owl", "arrived.owl", "gone.owl")) {
            for (suffix in suffixes) File(dir, name + suffix).writeText("test")
        }
        File(source, "arrived.owl").writeText("new source")
        File(dir, "custom.png").writeText("not generated")
        File(dir, "themes").mkdir()
        File(dir, "folder.owl.png").mkdir()
        assertEquals(3, removeObsoletePreviews(source, dir, setOf("live.owl", "busy.owl")))
        for (name in listOf("live.owl", "busy.owl", "arrived.owl")) {
            for (suffix in suffixes) assertTrue(File(dir, name + suffix).isFile)
        }
        assertTrue(File(dir, "custom.png").isFile)
        assertTrue(File(dir, "themes").isDirectory)
        assertTrue(File(dir, "folder.owl.png").isDirectory)
        assertEquals(0, removeObsoletePreviews(source, dir, setOf("live.owl", "busy.owl")))
    }

    @Test
    fun ignoresSymlinkDirectoryAndFiles() {
        val source = tmp.newFolder("widgets")
        val outside = tmp.newFolder("outside")
        val original = File(outside, "gone.owl.png").apply { writeText("keep") }
        val link = File(source, ".preview")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertEquals(0, removeObsoletePreviews(source, link, emptySet()))
        assertTrue(original.isFile)
        link.delete()
        link.mkdir()
        val child = File(link, "gone.owl.png")
        Files.createSymbolicLink(child.toPath(), original.toPath())
        assertEquals(0, removeObsoletePreviews(source, link, emptySet()))
        assertTrue(Files.isSymbolicLink(child.toPath()))
        assertTrue(original.isFile)
    }
}
