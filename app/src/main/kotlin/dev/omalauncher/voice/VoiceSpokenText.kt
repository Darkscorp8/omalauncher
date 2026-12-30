package dev.omalauncher.voice

internal object VoiceSpokenText {
    private val CODE = Regex("```.*?```", RegexOption.DOT_MATCHES_ALL)
    private val LINK = Regex("\\[([^\\]]*)\\]\\([^)]*\\)")
    private val URL = Regex("https?://\\S+")
    private val MARKS = Regex("[*_#`>|~]")
    private val SPACES = Regex("\\s+")

    fun clean(s: String): String {
        var text = s
        if ("```" in text) text = CODE.replace(text, " ")
        if ('[' in text) text = LINK.replace(text, "$1")
        if ("http" in text) text = URL.replace(text, "a link")
        if (text.any { it in "*_#`>|~" }) text = MARKS.replace(text, "")
        return SPACES.replace(text, " ").trim { it == ' ' }
    }
}
