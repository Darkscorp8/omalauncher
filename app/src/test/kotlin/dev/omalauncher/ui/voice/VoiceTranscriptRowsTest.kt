package dev.omalauncher.ui.voice

import androidx.compose.runtime.mutableStateListOf
import dev.omalauncher.voice.VoiceSession.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class VoiceTranscriptRowsTest {
    @Test fun displayOrderKeysAndObjectIdentityMatchTheCopiedList() {
        val random = kotlin.random.Random(70114)
        repeat(2000) {
            val transcript = List(random.nextInt(300)) { i -> Entry(if (i % 2 == 0) "agent" else "you", "line $i") }
            val hearing = if (random.nextBoolean()) Entry(HEARING, "hearing") else null
            val reply = if (random.nextBoolean()) Entry("agent", "reply") else null
            val expected = buildList {
                if (hearing != null) add(hearing)
                if (reply != null) add(reply)
                addAll(transcript.asReversed())
            }
            val newest = expected.size - transcript.size
            val rows = VoiceTranscriptRows(transcript, hearing, reply)
            assertEquals(expected.size, rows.size)
            for (i in expected.indices) {
                assertSame(expected[i], rows[i])
                assertEquals(if (i < newest) expected[i].who else expected.size - 1 - i, rows.key(i))
            }
        }
    }

    @Test fun realComposeSnapshotIsStableAcrossTranscriptChanges() {
        val first = Entry("you", "first")
        val second = Entry("agent", "second")
        val third = Entry("you", "third")
        val history = mutableStateListOf(first, second)
        val snapshot = history.toList()
        assertSame(snapshot, history.toList())
        val rows = VoiceTranscriptRows(snapshot, Entry(HEARING, "now"), null)
        history[0] = third
        history.add(first)
        history.removeAt(1)
        assertEquals(listOf(first, second), snapshot)
        assertSame(second, rows[1])
        assertSame(first, rows[2])
        assertEquals(listOf("hearing", 1, 0), (0 until rows.size).map(rows::key))
        val fresh = VoiceTranscriptRows(history.toList(), null, null)
        assertEquals(listOf(first, third), (0 until fresh.size).map { fresh[it] })
        assertEquals(listOf(1, 0), (0 until fresh.size).map(fresh::key))
    }
}
