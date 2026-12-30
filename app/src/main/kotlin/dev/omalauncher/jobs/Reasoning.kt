package dev.omalauncher.jobs

class Reasoning(
    private val everyMs: Long = PUBLISH_EVERY_MS,
    private val shownChars: Int = SHOWN_CHARS,
) {
    private val text = StringBuilder()
    private var publishedAtMs: Long? = null
    private var scanStart = 0
    private var completeStart = 0
    private var completeEnd = 0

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
        val offset = scanStart
        val matcher = SENTENCE_BREAK.matcher(text.substring(offset))
        var start = offset
        var bestStart = completeStart
        var bestEnd = completeEnd
        var found = matcher.find()
        while (true) {
            var from = start
            var to = if (found) offset + matcher.start() else text.length
            while (from < to && text[from].isWhitespace()) from++
            if (from < to) {
                while (to > from && text[to - 1].isWhitespace()) to--
                bestStart = from
                bestEnd = to
            }
            if (!found) break
            start = offset + matcher.end()
            if (start < text.length) {
                scanStart = start
                completeStart = bestStart
                completeEnd = bestEnd
            }
            found = matcher.find()
        }
        if (bestStart == bestEnd) return null
        require(shownChars >= 0) { "Requested character count $shownChars is less than zero." }
        return if (bestEnd - bestStart > shownChars) "…" + text.substring(bestEnd - shownChars, bestEnd) else text.substring(bestStart, bestEnd)
    }

    fun take(): String? {
        val all = text.toString().trim()
        text.clear()
        scanStart = 0
        completeStart = 0
        completeEnd = 0
        return all.ifEmpty { null }
    }

    companion object {
        const val PUBLISH_EVERY_MS = 1_000L
        const val SHOWN_CHARS = 160
        private const val BOUNDARY = ".!?:\n"
        private val SENTENCE_BREAK = Regex("(?<=[.!?])\\s+|\\n+").toPattern()
    }
}
