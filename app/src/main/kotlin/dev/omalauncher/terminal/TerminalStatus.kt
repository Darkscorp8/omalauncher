package dev.omalauncher.terminal

enum class WhenDone {
    CLOSE,
    KEEP_FAILED,
    KEEP,
    ;

    internal fun keeps(exitCode: Int): Boolean =
        when (this) {
            CLOSE -> false
            KEEP_FAILED -> exitCode != 0
            KEEP -> true
        }
}

sealed interface TerminalStatus {
    data object Working : TerminalStatus

    data class Waiting(
        val text: String?,
    ) : TerminalStatus

    data class Ended(
        val exitCode: Int,
    ) : TerminalStatus
}
