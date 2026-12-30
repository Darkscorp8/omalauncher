package dev.omalauncher.voice

internal class SpeechPhraseBuffer(
    initialCapacity: Int,
    private val recordingCapacity: Int,
) {
    init {
        require(initialCapacity > 0 && recordingCapacity >= initialCapacity)
    }

    private var storage = FloatArray(initialCapacity)
    private var head = 0
    private var used = 0

    fun append(samples: FloatArray) {
        if (samples.size > storage.size - used) {
            val grown = FloatArray(maxOf(recordingCapacity, storage.size * 2, used + samples.size))
            copyInto(grown)
            storage = grown
            head = 0
        }
        val at = (head + used) % storage.size
        val first = minOf(samples.size, storage.size - at)
        samples.copyInto(storage, at, 0, first)
        if (first < samples.size) samples.copyInto(storage, 0, first)
        used += samples.size
    }

    fun keepLast(count: Int) {
        require(count >= 0)
        if (used <= count) return
        head = (head + used - count) % storage.size
        used = count
    }

    fun snapshot(): FloatArray = FloatArray(used).also(::copyInto)

    fun clear() {
        head = 0
        used = 0
    }

    private fun copyInto(dest: FloatArray) {
        val first = minOf(used, storage.size - head)
        storage.copyInto(dest, 0, head, head + first)
        if (first < used) storage.copyInto(dest, first, 0, used - first)
    }
}
