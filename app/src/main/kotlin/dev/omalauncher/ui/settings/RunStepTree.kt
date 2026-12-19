package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.RunTimeline
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.voice.SubagentStatus

internal sealed interface RunEntry {
    data class Line(
        val event: RunTimelineEvent,
    ) : RunEntry

    data class Subagent(
        val id: String,
    ) : RunEntry
}

internal class SubagentNode(
    val id: String,
    val parent: String?,
    val depth: Int,
    val label: String?,
    val status: SubagentStatus?,
    val entries: List<RunEntry>,
    val stepCount: Int,
    private val firstAtMs: Long,
    private val lastAtMs: Long,
) {
    val opensScreen: Boolean get() = depth > 1

    fun elapsedMs(nowMs: Long): Long = ((if (status?.working == true) nowMs else lastAtMs) - firstAtMs).coerceAtLeast(0L)
}

internal class RunTree(
    val entries: List<RunEntry>,
    val nodes: Map<String, SubagentNode>,
) {
    fun node(id: String): SubagentNode? = nodes[id]
}

internal fun buildRunTree(timeline: List<RunTimelineEvent>): RunTree {
    val events = timeline.filter { it.kind != INSTRUCTION_EVENT }
    val subagentEvents = events.filter { it.kind == RunTimeline.SUBAGENT }
    val ids = subagentEvents.mapNotNull { it.nodeId() }.distinct()
    val parents =
        resolveParents(
            ids,
            ids.associateWith { id ->
                subagentEvents.filter { it.nodeId() == id }.mapNotNull { it.parent?.takeIf { parent -> parent.isNotBlank() } }.lastOrNull()
            },
        )

    val containers = HashMap<String?, MutableList<RunEntry>>()
    val placed = HashSet<String>()
    for (event in events) {
        val node = event.nodeId()?.takeIf { parents.containsKey(it) }
        if (event.kind == RunTimeline.SUBAGENT && node != null) {
            if (placed.add(node)) containers.getOrPut(parents.getValue(node)) { ArrayList() }.add(RunEntry.Subagent(node))
        } else {
            containers.getOrPut(node) { ArrayList() }.add(RunEntry.Line(event))
        }
    }

    val nodes =
        ids.associateWith { id ->
            val own = events.filter { it.nodeId() == id }
            val updates = subagentEvents.filter { it.nodeId() == id }
            SubagentNode(
                id = id,
                parent = parents.getValue(id),
                depth = depthOf(id, parents),
                label = updates.mapNotNull { it.args.firstOrNull()?.takeIf { label -> label.isNotBlank() } }.lastOrNull(),
                status = updates.lastOrNull()?.args?.getOrNull(1)?.let { SubagentStatus.parse(it) },
                entries = containers[id].orEmpty(),
                stepCount = own.count { it.kind == RunTimeline.STEP },
                firstAtMs = own.minOfOrNull { it.atMs } ?: 0L,
                lastAtMs = own.maxOfOrNull { it.atMs } ?: 0L,
            )
        }
    return RunTree(containers[null].orEmpty(), nodes)
}

private fun RunTimelineEvent.nodeId(): String? = node?.takeIf { it.isNotBlank() }

private fun resolveParents(
    ids: List<String>,
    raw: Map<String, String?>,
): Map<String, String?> {
    val resolved = HashMap<String, String?>()
    fun current(id: String): String? = if (resolved.containsKey(id)) resolved[id] else raw[id]
    for (id in ids) {
        val parent = raw[id]?.takeIf { it != id && raw.containsKey(it) }
        if (parent == null) {
            resolved[id] = null
            continue
        }
        val seen = HashSet<String>()
        var cursor: String? = parent
        var cycle = false
        while (cursor != null && seen.add(cursor)) {
            if (cursor == id) {
                cycle = true
                break
            }
            cursor = current(cursor)?.takeIf { raw.containsKey(it) }
        }
        resolved[id] = if (cycle) null else parent
    }
    return resolved
}

private fun depthOf(
    id: String,
    parents: Map<String, String?>,
): Int {
    var depth = 1
    var cursor = parents[id]
    while (cursor != null && depth <= parents.size) {
        depth++
        cursor = parents[cursor]
    }
    return depth
}
