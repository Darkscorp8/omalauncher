package dev.omalauncher.linux

import dev.omalauncher.storage.Transfer
import dev.omalauncher.storage.TransferJournal
import dev.omalauncher.storage.symlinksAllowed
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

class GuestPasteTest {
    @get:Rule val dir = TemporaryFolder()

    private val root by lazy { dir.newFolder("arch") }

    private val fs by lazy { GuestFs({ File(root, it.removePrefix("/")) }) }

    private val transfer by lazy { Transfer(TransferJournal(dir.newFolder("transfers"))) }

    private fun file(
        path: String,
        text: String,
    ) = File(root, path.removePrefix("/")).also {
        it.parentFile!!.mkdirs()
        it.writeText(text)
    }

    private fun paste(
        paths: List<String>,
        into: String,
        move: Boolean,
    ) = runBlocking { fs.paste(paths, into, move, transfer).collect {} }

    private fun text(path: String) = File(root, path.removePrefix("/")).readText()

    private fun exists(path: String) = Files.exists(File(root, path.removePrefix("/")).toPath(), LinkOption.NOFOLLOW_LINKS)

    @Test fun aCopyLeavesTheSourceAndNamesTheCopyWhenTheFolderHasOne() {
        file("/root/a.txt", "a")
        file("/root/out/a.txt", "old")
        paste(listOf("/root/a.txt"), "/root/out", move = false)
        assertEquals("a", text("/root/out/a (copy).txt"))
        assertEquals("old", text("/root/out/a.txt"))
        assertEquals("a", text("/root/a.txt"))
    }

    @Test fun aMoveTakesTheFileAway() {
        file("/root/a.txt", "a")
        file("/root/out/keep", "k")
        paste(listOf("/root/a.txt"), "/root/out", move = true)
        assertFalse(exists("/root/a.txt"))
        assertEquals("a", text("/root/out/a.txt"))
    }

    @Test fun aMoveIntoItsOwnFolderDoesNothing() {
        file("/root/a.txt", "a")
        paste(listOf("/root/a.txt"), "/root", move = true)
        assertEquals("a", text("/root/a.txt"))
        assertFalse(exists("/root/a (copy).txt"))
    }

    @Test fun aFolderCopiesWithItsContentsAndItsLinks() {
        file("/usr/share/x", "shared")
        file("/root/proj/main.txt", "m")
        file("/root/proj/sub/deep.txt", "d")
        File(root, "root/out").mkdirs()
        assumeTrue(symlinksAllowed(dir.root))
        Files.createSymbolicLink(File(root, "root/proj/link").toPath(), File("/usr/share/x").toPath())
        paste(listOf("/root/proj"), "/root/out", move = false)
        assertEquals("d", text("/root/out/proj/sub/deep.txt"))
        assertEquals(
            Files.readSymbolicLink(File(root, "root/proj/link").toPath()).toString(),
            Files.readSymbolicLink(File(root, "root/out/proj/link").toPath()).toString(),
        )
        assertEquals("m", text("/root/proj/main.txt"))
    }

    @Test fun aFolderIsNotPastedIntoItself() {
        file("/root/proj/main.txt", "m")
        File(root, "root/proj/inner").mkdirs()
        val failed = runCatching { paste(listOf("/root/proj"), "/root/proj/inner", move = false) }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(emptyList<String>(), File(root, "root/proj/inner").list()!!.toList())
    }
}
