package dev.omalauncher.jobs

class Reasoning(
    private val everyMs: Long = PUBLISH_EVERY_MS,
    private val shownChars: Int = SHOWN_CHARS,
) {
    private val text = StringBuilder()
    private var publishedAtMs: Long? = null

    fun append(
        delta: String,
        nowMs: Long,
    ): String? {
        text.append(delta)
        if (delta.none { it in BOUNDARY } || publishedAtMs?.let { nowMs - it < everyMs } == true) return null
        val line = latest() ?: return null
        publishedAtMs = nowMs
        return line
    }

    fun latest(): String? {
        val sentence = SENTENCE_BREAK.split(text.toString()).lastOrNull { it.isNotBlank() }?.trim() ?: return null
        return if (sentence.length > shownChars) "…" + sentence.takeLast(shownChars) else sentence
    }

    fun take(): String? {
        val all = text.toString().trim()
        text.clear()
        return all.ifEmpty { null }
    }

    companion object {
        const val PUBLISH_EVERY_MS = 1_000L
        const val SHOWN_CHARS = 160
        private const val BOUNDARY = ".!?:\n"
        private val SENTENCE_BREAK = Regex("(?<=[.!?])\\s+|\\n+")
    }
}
