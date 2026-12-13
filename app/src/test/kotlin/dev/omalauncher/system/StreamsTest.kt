package dev.omalauncher.system

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamsTest {
    @Test fun aStreamWithinTheLimitIsCopiedWhole() {
        val bytes = ByteArray(20_000) { it.toByte() }
        val out = ByteArrayOutputStream()
        assertTrue(ByteArrayInputStream(bytes).copyUpTo(out, bytes.size.toLong()))
        assertArrayEquals(bytes, out.toByteArray())
    }

    @Test fun anEmptyStreamIsCopiedWhole() {
        val out = ByteArrayOutputStream()
        assertTrue(ByteArrayInputStream(ByteArray(0)).copyUpTo(out, 0))
        assertArrayEquals(ByteArray(0), out.toByteArray())
    }

    @Test fun aStreamOnePastTheLimitIsRefused() {
        val out = ByteArrayOutputStream()
        assertFalse(ByteArrayInputStream(ByteArray(20_000)).copyUpTo(out, 19_999))
        assertTrue(out.size() <= 19_999)
    }
}
