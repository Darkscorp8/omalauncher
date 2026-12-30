package dev.omalauncher.voice

import dev.omalauncher.voice.VoiceSession.Entry
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.util.IdentityHashMap

internal object VoiceTranscriptEncoding {
    fun shouldStream(lines: List<Entry>): Boolean {
        if (lines.size < 2) return false
        var chars = 0L
        var largest = 0L
        for (entry in lines) {
            val size = sizeOf(entry)
            chars += size
            largest = maxOf(largest, size)
        }
        return chars >= STREAM_AT_CHARS && largest <= chars / 2
    }

    fun bytes(lines: List<Entry>): ByteArray =
        VoiceFiles.encode(JSONArray(lines.map(::entry))).toByteArray()

    fun stream(lines: List<Entry>, out: OutputStream) {
        val frame = VoiceFiles.encode(JSONArray())
        val bracket = frame.indexOf("[]")
        check(bracket >= 0)
        val buffered = out.buffered()
        buffered.write(frame.substring(0, bracket + 1).toByteArray())
        var batch = JSONArray()
        var chars = 0L
        var written = false
        fun flush() {
            if (batch.length() == 0) return
            val bytes = batch.toString().toByteArray()
            check(bytes.first() == '['.code.toByte() && bytes.last() == ']'.code.toByte())
            if (written) buffered.write(','.code)
            buffered.write(bytes, 1, bytes.size - 2)
            written = true
            batch = JSONArray()
            chars = 0L
        }
        for (line in lines) {
            val size = sizeOf(line)
            if (chars + size > BATCH_CHARS) flush()
            batch.put(entry(line))
            chars += size
            if (chars >= BATCH_CHARS) flush()
        }
        flush()
        buffered.write(frame.substring(bracket + 1).toByteArray())
        buffered.flush()
    }

    internal class Records(
        private val maxBytes: Int = 512 * 1024,
        private val maxEntries: Int = VoiceStore.MAX_LINES,
    ) {
        init {
            require(maxBytes >= 0 && maxEntries >= 0)
        }

        private class Record(val entry: WeakReference<Entry>, val bytes: ByteArray)

        private val cached = ArrayList<Record>()
        private var bytesHeld = 0
        internal val retainedBytes get() = bytesHeld
        internal val retainedEntries get() = cached.size

        private val frame by lazy(LazyThreadSafetyMode.NONE) {
            val empty = VoiceFiles.encode(JSONArray())
            val bracket = empty.indexOf("[]")
            check(bracket >= 0)
            empty.substring(0, bracket + 1).toByteArray() to empty.substring(bracket + 1).toByteArray()
        }

        fun clear() {
            cached.clear()
            bytesHeld = 0
        }

        fun write(lines: List<Entry>, out: OutputStream) {
            if (lines.size < 2) {
                clear()
                out.write(bytes(lines))
                return
            }
            val live = IdentityHashMap<Entry, ByteArray?>(lines.size)
            for (line in lines) live[line] = null
            var kept = 0
            for (i in cached.indices) {
                val record = cached[i]
                val entry = record.entry.get()
                if (entry != null && live.containsKey(entry)) {
                    cached[kept++] = record
                    live[entry] = record.bytes
                } else {
                    bytesHeld -= record.bytes.size
                }
            }
            cached.subList(kept, cached.size).clear()

            val buffered = out.buffered()
            buffered.write(frame.first)
            var written = false
            for (line in lines) {
                val record = live[line] ?: entry(line).toString().toByteArray().also { encoded ->
                    if (cached.size < maxEntries && encoded.size <= MAX_RECORD_BYTES && encoded.size <= maxBytes - bytesHeld) {
                        cached += Record(WeakReference(line), encoded)
                        live[line] = encoded
                        bytesHeld += encoded.size
                    }
                }
                if (written) buffered.write(','.code)
                buffered.write(record)
                written = true
            }
            buffered.write(frame.second)
            buffered.flush()
        }
    }

    private fun entry(line: Entry): JSONObject = json("who" to line.who, "text" to line.text)

    private fun sizeOf(line: Entry): Long = line.who.length.toLong() + line.text.length

    private const val STREAM_AT_CHARS = 256L * 1024
    private const val BATCH_CHARS = 32L * 1024
    private const val MAX_RECORD_BYTES = 64 * 1024
}
