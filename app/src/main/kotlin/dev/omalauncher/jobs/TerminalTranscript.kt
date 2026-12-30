package dev.omalauncher.jobs

internal class TerminalTranscript {
    private var last: ByteArray? = null

    fun retain(snapshot: ByteArray?) {
        if (snapshot != null && snapshot.isNotEmpty()) last = snapshot
    }

    fun finish(): String? = last?.decodeToString()?.trim()?.ifEmpty { null }
}
