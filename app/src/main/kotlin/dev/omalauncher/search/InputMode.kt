package dev.omalauncher.search

enum class InputModeKind(
    val token: Char,
) {
    AGENT('@'),
    TERMINAL('>'),
    ACTION('/'),
    FILES('#'),
    CALCULATOR('='),
    SETTINGS(':'),
    SCENARIO('!'),
    ;

    companion object {
        fun fromToken(c: Char): InputModeKind? = entries.firstOrNull { it.token == c }
    }
}

data class ParsedInput(
    val mode: InputModeKind?,
    val body: String,
    val escaped: Boolean,
    val raw: String,
)

object InputModeParser {
    fun parseLeadingToken(raw: String): ParsedInput {
        if (raw.isEmpty()) return ParsedInput(null, "", escaped = false, raw = raw)
        if (raw[0] == '\\') {
            val next = raw.getOrNull(1)
            if (next != null && (InputModeKind.fromToken(next) != null || next == '\\')) {
                return ParsedInput(null, raw.substring(1), escaped = true, raw = raw)
            }
            return ParsedInput(null, raw, escaped = false, raw = raw)
        }
        val mode = InputModeKind.fromToken(raw[0])
        return if (mode != null) {
            ParsedInput(mode, raw.substring(1).trimStart(), escaped = false, raw = raw)
        } else {
            ParsedInput(null, raw, escaped = false, raw = raw)
        }
    }

    fun detectTypedPrefix(
        previous: String,
        updated: String,
        currentMode: InputModeKind?,
        pasted: Boolean = updated.length - previous.length > 1,
    ): Pair<InputModeKind?, String> {
        if (currentMode != null || pasted) return currentMode to updated
        if (previous.isEmpty() && updated.length == 1) {
            val mode = InputModeKind.fromToken(updated[0])
            if (mode != null) return mode to ""
        }
        return null to updated
    }

    fun effectiveQuery(
        text: String,
        mode: InputModeKind?,
    ): String {
        if (mode != null) return text.trim()
        return parseLeadingToken(text).body.trim()
    }
}

enum class SubmitOutcome {
    HANDLED_BY_DRAWER,
    HANDLED_BY_MODE,
    SEND_TO_AGENT,
    BLOCKED_EXPLICIT_ONLY,
    NOTHING,
}

object PromptDispatch {
    fun decideSubmit(
        text: String,
        mode: InputModeKind?,
        explicitOnly: Boolean,
        drawerHandled: Boolean,
    ): SubmitOutcome {
        if (mode != null) return SubmitOutcome.HANDLED_BY_MODE
        if (drawerHandled) return SubmitOutcome.HANDLED_BY_DRAWER
        if (text.isBlank()) return SubmitOutcome.NOTHING
        if (explicitOnly) return SubmitOutcome.BLOCKED_EXPLICIT_ONLY
        return SubmitOutcome.SEND_TO_AGENT
    }

    fun allowVoiceAutoSend(
        explicitOnly: Boolean,
        hold: Boolean,
        cancelled: Boolean,
        heard: String,
    ): Boolean = !explicitOnly && hold && !cancelled && heard.isNotEmpty()
}
