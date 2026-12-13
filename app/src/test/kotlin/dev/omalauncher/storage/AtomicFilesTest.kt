package dev.omalauncher.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AtomicFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun replacesAnExistingFile() {
        val file = File(tmp.root, "a.conf")
        file.writeText("old")
        AtomicFiles.write(file, "new".toByteArray())
        assertEquals("new", file.readText())
    }

    @Test fun createsANewFileAndItsFolders() {
        val file = File(tmp.root, "deep/er/a.conf")
        AtomicFiles.write(file, "v1".toByteArray())
        assertEquals("v1", file.readText())
    }

    @Test fun aFailedProducerLeavesOldContentAndNoTemp() {
        val file = File(tmp.root, "a.conf")
        file.writeText("old")
        val failed =
            runCatching {
                AtomicFiles.write(file) { out ->
                    out.write("half".toByteArray())
                    throw IOException("gone")
                }
            }
        assertTrue(failed.isFailure)
        assertEquals("old", file.readText())
        assertEquals(setOf("a.conf"), tmp.root.list()!!.toSet())
    }

    @Test fun noTempIsLeftAfterSuccess() {
        val file = File(tmp.root, "a.conf")
        AtomicFiles.write(file) { it.write("v1".toByteArray()) }
        AtomicFiles.write(file) { it.write("v2".toByteArray()) }
        assertEquals("v2", file.readText())
        assertEquals(setOf("a.conf"), tmp.root.list()!!.toSet())
    }
}
