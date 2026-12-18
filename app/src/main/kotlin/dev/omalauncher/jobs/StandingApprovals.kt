package dev.omalauncher.jobs

import dev.omalauncher.voice.Steps
import java.util.concurrent.ConcurrentHashMap

internal class StandingApprovals {
    private val asked = ConcurrentHashMap<String, String>()
    private val always: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun covers(key: String): Boolean = Steps.covered(key, always)

    fun asked(
        id: String,
        key: String,
    ) {
        asked[id] = key
    }

    fun answered(
        id: String,
        allow: Boolean,
        always: Boolean,
    ) {
        val key = asked.remove(id) ?: return
        if (allow && always) this.always += key
    }
}
