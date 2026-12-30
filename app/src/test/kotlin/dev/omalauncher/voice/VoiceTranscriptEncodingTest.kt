package dev.omalauncher.voice

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.voice.VoiceSession.Entry
import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class VoiceTranscriptEncodingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun original(lines: List<Entry>): ByteArray =
        VoiceFiles.encode(JSONArray(lines.map { json("who" to it.who, "text" to it.text) })).toByteArray()

    @Test fun streamedBytesMatchTheOriginalSerializer() {
        val edge = listOf("", "a", "猫🙂", "quotes \" and slash / \\", "</html>", "\r\n\t", "\u0000\u0008\u000c\u001f", "\u2028\u2029\u00a0", "\ud800", "\udc00", "\ud800x\udc00")
        val random = kotlin.random.Random(93816)
        val fixtures = listOf(
            emptyList(),
            edge.mapIndexed { i, text -> Entry(edge[(i + 3) % edge.size], text) },
            List(200) { Entry("agent", edge[it % edge.size].repeat(1000)) },
        )
        for (lines in fixtures) {
            val out = ByteArrayOutputStream()
            VoiceTranscriptEncoding.stream(lines, out)
            assertArrayEquals(original(lines), out.toByteArray())
            assertArrayEquals(original(lines), VoiceTranscriptEncoding.bytes(lines))
        }
        repeat(100) {
            val lines = List(random.nextInt(50)) {
                Entry(edge[random.nextInt(edge.size)], List(random.nextInt(60)) { edge[random.nextInt(edge.size)] }.joinToString(""))
            }
            val out = ByteArrayOutputStream()
            VoiceTranscriptEncoding.stream(lines, out)
            assertArrayEquals(original(lines), out.toByteArray())
        }
    }

    @Test fun onlyLargeSnapshotsSelectStreaming() {
        assertFalse(VoiceTranscriptEncoding.shouldStream(emptyList()))
        assertFalse(VoiceTranscriptEncoding.shouldStream(listOf(Entry("a", "x".repeat(600000)))))
        assertFalse(VoiceTranscriptEncoding.shouldStream(List(2) { Entry("a", "x".repeat(131070)) }))
        assertFalse(VoiceTranscriptEncoding.shouldStream(listOf(Entry("a", "x".repeat(300000)), Entry("a", "small"))))
        assertTrue(VoiceTranscriptEncoding.shouldStream(List(2) { Entry("a", "x".repeat(131071)) }))
    }

    @Test fun failedStreamDoesNotPublishAPartialTranscript() {
        val file = tmp.newFile("transcript.json")
        val original = byteArrayOf(1, 2, 3)
        file.writeBytes(original)
        val lines = listOf(Entry("agent", "large entry ".repeat(10000)))
        val failure = runCatching {
            AtomicFiles.write(file) { output ->
                val failing = object : OutputStream() {
                    override fun write(b: Int) {
                        output.write(b)
                        error("write failed")
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        output.write(b, off, minOf(10, len))
                        error("write failed")
                    }
                }
                VoiceTranscriptEncoding.stream(lines, failing)
            }
        }
        assertTrue(failure.isFailure)
        assertArrayEquals(original, file.readBytes())
        assertTrue(file.parentFile!!.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
}
