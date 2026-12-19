package dev.omalauncher.jobs

import dev.omalauncher.voice.LinkEvent

internal class SubagentHold {
    private val working = HashSet<String>()
    private var held: LinkEvent.Done? = null

    fun turnEnded(done: LinkEvent.Done): LinkEvent.Done? {
        if (working.isEmpty()) return done
        held = done
        return null
    }

    fun subagent(node: LinkEvent.Subagent): LinkEvent.Done? {
        if (node.status.working) working += node.id else working -= node.id
        if (working.isNotEmpty()) return null
        return held.also { held = null }
    }
}
