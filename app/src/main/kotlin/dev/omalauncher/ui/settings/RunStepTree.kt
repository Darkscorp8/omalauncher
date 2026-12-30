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

private class NodeAggregate {
    var parent: String? = null
    var label: String? = null
    var status: String? = null
    var stepCount = 0
    var firstAtMs = Long.MAX_VALUE
    var lastAtMs = Long.MIN_VALUE
}

internal fun buildRunTree(timeline: List<RunTimelineEvent>): RunTree {
    val aggregates = LinkedHashMap<String, NodeAggregate>()
    for (event in timeline) {
        if (event.kind != RunTimeline.SUBAGENT) continue
        val id = event.nodeId() ?: continue
        val aggregate = aggregates.getOrPut(id) { NodeAggregate() }
        event.parent?.takeIf { it.isNotBlank() }?.let { aggregate.parent = it }
        event.args.firstOrNull()?.takeIf { it.isNotBlank() }?.let { aggregate.label = it }
        aggregate.status = event.args.getOrNull(1)
    }
    val ids = aggregates.keys.toList()
    val parents = resolveParents(ids, aggregates.mapValues { it.value.parent })

    val containers = HashMap<String?, MutableList<RunEntry>>()
    val placed = HashSet<String>()
    for (event in timeline) {
        if (event.kind == INSTRUCTION_EVENT) continue
        val id = event.nodeId()
        val aggregate = if (id == null) null else aggregates[id]
        val node = if (aggregate == null) null else id
        if (aggregate != null) {
            if (event.kind == RunTimeline.STEP) aggregate.stepCount++
            aggregate.firstAtMs = minOf(aggregate.firstAtMs, event.atMs)
            aggregate.lastAtMs = maxOf(aggregate.lastAtMs, event.atMs)
        }
        if (event.kind == RunTimeline.SUBAGENT && node != null) {
            if (placed.add(node)) containers.getOrPut(parents.getValue(node)) { ArrayList() }.add(RunEntry.Subagent(node))
        } else {
            containers.getOrPut(node) { ArrayList() }.add(RunEntry.Line(event))
        }
    }

    val nodes =
        aggregates.mapValues { (id, aggregate) ->
            SubagentNode(
                id = id,
                parent = parents.getValue(id),
                depth = depthOf(id, parents),
                label = aggregate.label,
                status = aggregate.status?.let { SubagentStatus.parse(it) },
                entries = containers[id].orEmpty(),
                stepCount = aggregate.stepCount,
                firstAtMs = aggregate.firstAtMs,
                lastAtMs = aggregate.lastAtMs,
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
