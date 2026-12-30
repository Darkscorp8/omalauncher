package dev.omalauncher.terminal

import dev.omalauncher.HostNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class PtyNativeTest {
    private inline fun terminal(script: String, block: (Int, IntArray) -> Unit) {
        val wake = requireNotNull(PtyNative.wakePipe())
        val started = try {
            requireNotNull(PtyNative.start(arrayOf("/bin/sh", "-c", script), arrayOf("PATH=/usr/bin:/bin"), "/", 24, 80, true))
        } catch (failure: Throwable) {
            wake.forEach(PtyNative::close)
            throw failure
        }
        try {
            block(started[0], wake)
        } finally {
            PtyNative.close(started[0])
            wake.forEach(PtyNative::close)
            PtyNative.waitFor(started[1])
        }
    }

    @Test(timeout = 10000) fun shortReadChangesOnlyReturnedBytes() {
        for (capacity in listOf(16, 8191, 8192, 65536, 65537)) {
            terminal("printf X") { fd, wake ->
                val bytes = ByteArray(capacity) { 0x7a }
                assertEquals("capacity $capacity", 1, PtyNative.read(fd, wake[0], bytes))
                assertEquals('X'.code.toByte(), bytes[0])
                assertTrue((1 until capacity).all { bytes[it] == 0x7a.toByte() })
                assertEquals(-1, PtyNative.read(fd, wake[0], bytes))
                assertEquals('X'.code.toByte(), bytes[0])
                assertTrue((1 until capacity).all { bytes[it] == 0x7a.toByte() })
            }
        }
    }

    @Test(timeout = 10000) fun wakeLeavesBufferUnchanged() {
        terminal("printf X") { fd, wake ->
            val bytes = ByteArray(65536) { 0x7a }
            PtyNative.wake(wake[1])
            assertEquals(0, PtyNative.read(fd, wake[0], bytes))
            assertTrue(bytes.all { it == 0x7a.toByte() })
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun build() = HostNative.load("pty.c")
    }
}
