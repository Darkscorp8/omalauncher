package dev.omalauncher.ui.voice

import dev.omalauncher.voice.VoiceSession.Entry

internal class VoiceTranscriptRows(
    private val transcript: List<Entry>,
    private val hearing: Entry?,
    private val reply: Entry?,
) {
    private val newest = (if (hearing != null) 1 else 0) + (if (reply != null) 1 else 0)
    val size: Int get() = transcript.size + newest

    operator fun get(index: Int): Entry {
        var i = index
        if (hearing != null) {
            if (i == 0) return hearing
            i--
        }
        if (reply != null) {
            if (i == 0) return reply
            i--
        }
        return transcript[transcript.lastIndex - i]
    }

    fun key(index: Int): Any = if (index < newest) this[index].who else size - 1 - index
}
