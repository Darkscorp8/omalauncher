package dev.omalauncher.storage

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DirectoryWatcherUsageTest {
    @Test
    fun `folders are watched only through DirectoryWatcher`() {
        val found =
            listOf("main", "foss", "play", "debug")
                .map { File("src/$it/kotlin/dev/omalauncher") }
                .filter { it.isDirectory }
                .flatMap { base ->
                    base.walk().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
                        val path = file.relativeTo(base).invariantSeparatorsPath
                        if (path == OWNER) {
                            emptyList()
                        } else {
                            file.readLines().withIndex().filter { (_, line) -> USE.containsMatchIn(line) }.map { (i, line) -> "$path:${i + 1}: ${line.trim()}" }
                        }
                    }
                }
        assertTrue(MESSAGE + found.joinToString("\n"), found.isEmpty())
    }

    private companion object {
        const val OWNER = "storage/DirectoryWatcher.kt"

        val USE = Regex("""\bFileObserver\s*\(""")

        const val MESSAGE =
            "Android delivers a folder's events to one FileObserver only, the one that started watching it last, and " +
                "stopping any of them stops the folder's watch for all. A second FileObserver on a folder the launcher " +
                "already watches silently cuts the first off. Watch with DirectoryWatcher.shared.watch(dir, mask) { event, name -> } " +
                "and close what it returns instead:\n"
    }
}
