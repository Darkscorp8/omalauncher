package dev.omalauncher.voice

internal class VoiceSentenceBuffer {
    private var text = StringBuilder()
    private var scanFrom = 0

    fun append(delta: String) {
        text.append(delta)
    }

    fun drain(final: Boolean, emit: (String) -> Unit) {
        val offset = scanFrom
        val endOfText = text.length
        val matcher = SENTENCE.matcher(text.substring(offset))
        var consumed = 0
        var complete = false
        try {
            while (matcher.find()) {
                val end = offset + matcher.end()
                if (end == endOfText && !final && text[endOfText - 1] != '\n') break
                emit(text.substring(consumed, end))
                consumed = end
            }
            if (final && (consumed until endOfText).any { !text[it].isWhitespace() }) {
                emit(text.substring(consumed, endOfText))
                consumed = endOfText
            }
            complete = true
        } finally {
            if (complete && final) {
                text.clear()
                scanFrom = 0
            } else {
                if (consumed > 0) text.delete(0, consumed)
                scanFrom = if (complete) (text.length - 3).coerceAtLeast(0) else 0
            }
            if (text.capacity() > 4096 && text.length < text.capacity() / 4) text = StringBuilder(text)
        }
    }

    private companion object {
        val SENTENCE = Regex("[.!?:;](\\s|$)|\\n").toPattern()
    }
}
