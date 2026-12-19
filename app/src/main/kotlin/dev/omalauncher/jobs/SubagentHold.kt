package dev.omalauncher.jobs

import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.SubagentStatus
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

internal const val SUBAGENT_QUIET_MS = 120_000L

internal fun ScheduledExecutorService.scheduleCancellable(
    delayMs: Long,
    block: () -> Unit,
): () -> Unit {
    val future = schedule({ block() }, delayMs, TimeUnit.MILLISECONDS)
    return { future.cancel(false) }
}

internal class SubagentHold(
    private val quietMs: Long,
    private val schedule: (delayMs: Long, block: () -> Unit) -> (() -> Unit),
    private val onQuiet: (unknown: List<LinkEvent.Subagent>, done: LinkEvent.Done) -> Unit,
) {
    private val working = LinkedHashMap<String, LinkEvent.Subagent>()
    private var held: LinkEvent.Done? = null
    private var generation = 0
    private var cancelQuiet: (() -> Unit)? = null

    fun turnEnded(done: LinkEvent.Done): LinkEvent.Done? {
        if (working.isEmpty()) return done
        held = done
        armQuiet()
        return null
    }

    fun subagent(node: LinkEvent.Subagent): LinkEvent.Done? {
        if (node.status.working) working[node.id] = node else working.remove(node.id)
        if (working.isNotEmpty()) {
            if (held != null) armQuiet()
            return null
        }
        disarm()
        return held.also { held = null }
    }

    fun unfinished(): List<LinkEvent.Subagent> {
        disarm()
        held = null
        val unknown = working.values.map { it.copy(status = SubagentStatus.UNKNOWN) }
        working.clear()
        return unknown
    }

    private fun armQuiet() {
        disarm()
        val gen = generation
        cancelQuiet = schedule(quietMs) { if (gen == generation) quietExpired() }
    }

    private fun disarm() {
        generation++
        cancelQuiet?.invoke()
        cancelQuiet = null
    }

    private fun quietExpired() {
        val done = held ?: return
        onQuiet(unfinished(), done)
    }
}
