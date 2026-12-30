package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProcShimScanTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    @Test
    fun readableStatDoesNotScanEvenWhenAnotherStandInIsRequired() {
        for (hidden in listOf(emptySet(), setOf("/proc/loadavg"), setOf("/proc/uptime"), setOf("/proc/uptime", "/proc/version", "/proc/vmstat"))) {
            val dir = tmp.newFolder()
            val existingStat = File(dir, "stat").apply { writeText("old stat") }
            var scans = 0
            val checks = ArrayList<String>()
            val shim = ProcShim(dir, readable = { path -> checks += path; path !in hidden }, ownCpuTicks = { scans++; 23L to 11L })
            assertEquals(hidden, shim.binds.keys)
            assertEquals(listOf("/proc/stat", "/proc/uptime", "/proc/loadavg", "/proc/version", "/proc/vmstat"), checks)
            assertEquals(0, scans)
            assertEquals("old stat", existingStat.readText())
            if ("/proc/uptime" in hidden) {
                assertTrue(shim.binds.getValue("/proc/uptime").readText().matches(Regex("[0-9]+\\.[0-9]{2} [0-9]+\\.[0-9]{2}\\n")))
            } else {
                assertFalse(File(dir, "uptime").exists())
            }
            assertEquals(0, scans)
        }
    }

    @Test
    fun hiddenStatStillScansAndWritesItsCpuCounters() {
        val dir = tmp.newFolder()
        val hidden = setOf("/proc/stat", "/proc/uptime")
        var scans = 0
        val shim = ProcShim(dir, readable = { it !in hidden }, ownCpuTicks = { scans++; 23L to 11L })
        assertEquals(hidden, shim.binds.keys)
        assertEquals(1, scans)
        assertTrue(shim.binds.getValue("/proc/stat").readText().startsWith("cpu  23 0 11 "))
        assertTrue(shim.binds.getValue("/proc/uptime").isFile)
        assertEquals(1, scans)
    }
}
