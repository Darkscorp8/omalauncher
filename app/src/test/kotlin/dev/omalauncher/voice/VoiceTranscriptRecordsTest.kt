package dev.omalauncher.voice

import dev.omalauncher.voice.VoiceSession.Entry
import dev.omalauncher.storage.AtomicFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTranscriptRecordsTest {
    private fun encoded(records: VoiceTranscriptEncoding.Records, lines: List<Entry>): ByteArray =
        ByteArrayOutputStream().also { records.write(lines, it) }.toByteArray()

    private fun expected(lines: List<Entry>): ByteArray =
        VoiceFiles.encode(org.json.JSONArray(lines.map { json("who" to it.who, "text" to it.text) })).toByteArray()

    @Test
    fun exactEncodingAcrossReorderedAndChangedIdentities() {
        val random = Random(41516)
        val parts = listOf("", "ordinary", "\u0000", "\n", "\r", "\t", "\b", "\u000c", "\"quoted\"", "\\x", "</script>", "slash/", "猫", "🙂", "\ud800", "\udc00", "\u2028", "\u2029", "\u0085", "\uFFFF")
        fun text(): String = List(random.nextInt(1, 15)) {
            if (random.nextInt(5) == 0) random.nextInt(0, 65536).toChar().toString() else parts.random(random)
        }.joinToString("")
        val records = VoiceTranscriptEncoding.Records(maxBytes = 2048, maxEntries = 40)
        val entries = MutableList(120) { Entry(text(), text()) }
        assertArrayEquals(expected(emptyList()), encoded(records, emptyList()))
        repeat(90) { turn ->
            val lines = when (turn % 6) {
                0 -> entries.shuffled(random)
                1 -> entries.take(12)
                2 -> entries.reversed() + entries.first()
                3 -> entries.map { if (random.nextBoolean()) Entry(it.who, it.text) else it }
                4 -> {
                    repeat(12) {
                        val i = random.nextInt(entries.size)
                        entries[i] = Entry(entries[i].who, text())
                    }
                    entries.toList()
                }
                else -> emptyList()
            }
            assertArrayEquals("turn $turn", expected(lines), encoded(records, lines))
            assertTrue(records.retainedBytes <= 2048)
            assertTrue(records.retainedEntries <= 40)
        }
    }

    @Test
    fun cacheStaysBoundedAndPrunesPreviousIdentities() {
        val records = VoiceTranscriptEncoding.Records(maxBytes = 140, maxEntries = 2)
        val first = Entry("you", "one")
        val second = Entry("agent", "two")
        val third = Entry("agent", "three")
        val giant = Entry("agent", "long".repeat(30_000))
        val lines = listOf(first, second, third, giant)
        assertArrayEquals(expected(lines), encoded(records, lines))
        assertEquals(2, records.retainedEntries)
        val smallBytes = records.retainedBytes
        assertArrayEquals(expected(lines), encoded(records, lines))
        assertEquals(smallBytes, records.retainedBytes)
        assertArrayEquals(expected(listOf(giant)), encoded(records, listOf(giant)))
        assertEquals(0, records.retainedEntries)
        assertEquals(0, records.retainedBytes)
        val generous = VoiceTranscriptEncoding.Records()
        val giantAndSmall = listOf(giant, third)
        assertArrayEquals(expected(giantAndSmall), encoded(generous, giantAndSmall))
        assertEquals(1, generous.retainedEntries)
        assertEquals(expected(listOf(third)).size - expected(emptyList()).size, generous.retainedBytes)
        assertArrayEquals(expected(listOf(third)), encoded(records, listOf(third)))
        assertEquals(0, records.retainedEntries)
        val repeated = listOf(third, third)
        assertArrayEquals(expected(repeated), encoded(records, repeated))
        assertEquals(1, records.retainedEntries)
        val switched = listOf(Entry("you", "switch one"), Entry("agent", "switch two"))
        assertArrayEquals(expected(switched), encoded(records, switched))
        assertEquals(2, records.retainedEntries)
        assertEquals(expected(switched).size - expected(emptyList()).size - 1, records.retainedBytes)
        records.clear()
        assertEquals(0, records.retainedEntries)
        assertEquals(0, records.retainedBytes)
        val disabled = VoiceTranscriptEncoding.Records(maxBytes = 0, maxEntries = 0)
        assertArrayEquals(expected(lines), encoded(disabled, lines))
        assertEquals(0, disabled.retainedEntries)
    }

    @Test
    fun failedWriteDoesNotPoisonNextSnapshot() {
        val lines = listOf(Entry("you", "a".repeat(12_000)), Entry("agent", "🐈".repeat(9_000)))
        val records = VoiceTranscriptEncoding.Records()
        val fail = object : OutputStream() {
            override fun write(b: Int) { throw IOException("full disk") }
            override fun write(b: ByteArray, off: Int, len: Int) { throw IOException("full disk") }
        }
        assertTrue(runCatching { records.write(lines, fail) }.isFailure)
        assertArrayEquals(expected(lines), encoded(records, lines))
        val changed = listOf(Entry(lines[0].who, lines[0].text + "!"), lines[1])
        assertArrayEquals(expected(changed), encoded(records, changed))
    }

    @Test
    fun atomicFailureLeavesOriginalFileAndCanRetryCachedRecords() {
        val root = Files.createTempDirectory("voice-record-failure").toFile()
        val file = File(root, "voice.json")
        val previous = byteArrayOf(12, 34, 56)
        val lines = listOf(Entry("you", "first"), Entry("agent", "a".repeat(20_000)))
        val records = VoiceTranscriptEncoding.Records()
        try {
            file.writeBytes(previous)
            val failure = runCatching {
                AtomicFiles.write(file) { output ->
                    records.write(lines, object : OutputStream() {
                        override fun write(b: Int) {
                            output.write(b)
                            throw IOException("write failed")
                        }
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            output.write(b, off, minOf(8, len))
                            throw IOException("write failed")
                        }
                    })
                }
            }
            assertTrue(failure.isFailure)
            assertArrayEquals(previous, file.readBytes())
            assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
            AtomicFiles.write(file) { records.write(lines, it) }
            assertArrayEquals(expected(lines), file.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun everyQueuedSnapshotAndPreviousSaveStaysOrdered() {
        val root = Files.createTempDirectory("voice-records-test").toFile()
        val store = VoiceStore(root)
        val file = File(root, "transcript-codex.json")
        val queueGate = CountDownLatch(1)
        val observations = ArrayList<ByteArray>()
        try {
            store.afterWrites { check(queueGate.await(10, TimeUnit.SECONDS)) }
            val a = Entry("you", "one")
            val b = Entry("agent", "two")
            val history = mutableListOf(a)
            store.saveTranscript("codex", history)
            store.afterWrites { observations += file.readBytes() }
            history += b
            store.saveTranscript("codex", history)
            store.afterWrites { observations += file.readBytes() }
            history.clear()
            store.saveTranscript("codex", history)
            store.afterWrites { observations += file.readBytes() }
            queueGate.countDown()
            store.awaitWrites()
            assertEquals(3, observations.size)
            assertArrayEquals(expected(listOf(a)), observations[0])
            assertArrayEquals(expected(listOf(a,b)), observations[1])
            assertArrayEquals(expected(emptyList()), observations[2])
            val previous = VoiceStore.Previous("prev", listOf(a,b))
            store.savePrevious("codex", previous)
            store.awaitWrites()
            assertEquals(previous.transcript, store.previous("codex")?.transcript)
            store.dropPrevious("codex")
            store.awaitWrites()
            assertTrue(!store.hasPrevious("codex"))
            store.saveTranscript("codex", listOf(a))
            store.awaitWrites()
            assertArrayEquals(expected(listOf(a)), file.readBytes())
        } finally {
            queueGate.countDown()
            store.awaitWrites()
            root.deleteRecursively()
        }
    }
}
