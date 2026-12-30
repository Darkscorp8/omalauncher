package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class TerminalTranscriptTest {
    private class Baseline {
        private val transcript = StringBuilder()

        fun retain(bytes: ByteArray?) {
            val snapshot = bytes?.decodeToString().orEmpty()
            if (snapshot.isNotEmpty()) {
                transcript.clear()
                transcript.append(snapshot)
            }
        }

        fun finish(): String? = transcript.toString().trim().ifEmpty { null }
    }

    @Test fun emptyOrClosedFormatterDoesNotReplaceLastNonemptySnapshot() {
        val t = TerminalTranscript()
        assertNull(t.finish())
        t.retain("previous line\nкошка 🐈 ".encodeToByteArray())
        t.retain(byteArrayOf())
        t.retain(null)
        assertEquals("previous line\nкошка 🐈", t.finish())
        t.retain(null)
        assertEquals("previous line\nкошка 🐈", t.finish())
    }

    @Test fun whitespaceOnlySnapshotReplacesLastTextExactlyAsBefore() {
        val t = TerminalTranscript()
        t.retain("previous".encodeToByteArray())
        t.retain(" \t\n\u00a0".encodeToByteArray())
        t.retain(null)
        assertNull(t.finish())
        t.retain("new".encodeToByteArray())
        assertEquals("new", t.finish())
    }

    @Test fun bomNullAndIncompleteUtf8StillReplaceNonemptySnapshotsExactly() {
        val old = Baseline()
        val new = TerminalTranscript()
        for (bytes in listOf(
            byteArrayOf(0),
            byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()),
            byteArrayOf(0xf0.toByte(), 0x9f.toByte()),
            byteArrayOf(0x80.toByte()),
            byteArrayOf(),
        )) {
            val text = "previous".encodeToByteArray()
            old.retain(text)
            new.retain(text)
            old.retain(bytes)
            new.retain(bytes)
            assertEquals(old.finish(), new.finish())
        }
    }

    @Test fun exactBaselineAcrossRandomSnapshotsIncludingMalformedUtf8() {
        val random = Random(24971)
        repeat(150) {
            val old = Baseline()
            val new = TerminalTranscript()
            repeat(150) {
                val bytes =
                    when (random.nextInt(5)) {
                        0 -> null
                        1 -> byteArrayOf()
                        2 -> random.nextBytes(random.nextInt(1, 256))
                        3 -> "hello\n${random.nextInt()}  🐈здравствуй\n".encodeToByteArray()
                        else -> "  \t\n".encodeToByteArray()
                    }
                old.retain(bytes)
                new.retain(bytes)
                assertEquals(old.finish(), new.finish())
            }
        }
    }
}
