package dev.omalauncher.jobs

import java.util.concurrent.ConcurrentHashMap

internal class StandingApprovals(
    private val store: AlwaysAllowStore,
    private val agent: String,
    private val project: String,
) {
    private val asked = ConcurrentHashMap<String, String>()

    fun covers(key: String?): Boolean = store.covers(agent, project, key)

    fun asked(
        id: String,
        key: String?,
    ) {
        if (key != null) asked[id] = key
    }

    fun withdrawn(id: String) {
        asked.remove(id)
    }

    fun answered(
        id: String,
        allow: Boolean,
        always: Boolean,
    ) {
        val key = asked.remove(id) ?: return
        if (allow && always) store.allow(agent, project, key)
    }
}
