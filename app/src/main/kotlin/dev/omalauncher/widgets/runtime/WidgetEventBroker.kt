package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.WidgetConnections
import dev.omalauncher.widgets.WidgetPermission
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.matchesParamType
import java.util.EnumMap

enum class DropReason {
    NO_CONNECTIONS,
    DISABLED,
    UNAUTHORIZED,
    RECEIVER_UNAVAILABLE,
    RECEIVER_PAUSED,
    MISSING_PORT,
    PAYLOAD_TOO_LARGE,
    INVALID_PAYLOAD,
    QUEUE_FULL,
    HOP_LIMIT,
}

data class DropRecord(
    val connectionId: String?,
    val sourceId: String,
    val sourcePort: String,
    val targetId: String?,
    val targetPort: String?,
    val reason: DropReason,
)

interface EventEndpoint {
    val widgetId: String
    val program: Program
    val isPaused: Boolean

    fun deliverEvent(
        port: String,
        value: Value,
        hop: Int,
        permissions: Set<String>,
    ): Boolean
}

fun interface PermissionChecker {
    fun hasPermissions(
        widgetId: String,
        required: Set<WidgetPermission>,
    ): Boolean
}

class WidgetEventBroker(
    private val connections: WidgetConnections,
    private val permissions: PermissionChecker,
    private val maxPayloadBytes: Int = DEFAULT_MAX_PAYLOAD_BYTES,
    private val maxQueueDepth: Int = DEFAULT_MAX_QUEUE_DEPTH,
    private val maxHops: Int = DEFAULT_MAX_HOPS,
) {
    data class Stats(
        val delivered: Long,
        val dropped: Long,
        val dropsByReason: Map<DropReason, Long>,
    )

    private data class QueuedEvent(
        val connectionId: String,
        val sourceId: String,
        val sourcePort: String,
        val targetId: String,
        val targetPort: String,
        val value: Value,
        val hop: Int,
        val permissions: Set<String>,
    )

    private val lock = Any()
    private val endpoints = HashMap<String, EventEndpoint>()
    private val queues = HashMap<String, ArrayDeque<QueuedEvent>>()
    private val draining = HashSet<String>()
    private val drops = ArrayDeque<DropRecord>()
    private val dropCounts = EnumMap<DropReason, Long>(DropReason::class.java)
    private var deliveredCount = 0L
    private var droppedCount = 0L

    fun register(endpoint: EventEndpoint) {
        synchronized(lock) {
            endpoints[endpoint.widgetId] = endpoint
        }
    }

    fun unregister(widgetId: String) {
        synchronized(lock) {
            endpoints.remove(widgetId)
            val affected =
                queues.entries
                    .filter { (_, q) -> q.any { it.sourceId == widgetId || it.targetId == widgetId } }
                    .map { it.key }
            for (connId in affected) {
                dropQueueLocked(connId, DropReason.RECEIVER_UNAVAILABLE)
            }
        }
    }

    fun onConnectionsChanged() {
        val activeById = connections.all().associateBy { it.id }
        synchronized(lock) {
            for (connId in queues.keys.toList()) {
                val conn = activeById[connId]
                if (conn == null || !conn.enabled) {
                    dropQueueLocked(connId, DropReason.DISABLED)
                }
            }
        }
    }

    fun onPermissionsChanged() {
        val activeById = connections.all().associateBy { it.id }
        synchronized(lock) {
            for (connId in queues.keys.toList()) {
                val q = queues[connId] ?: continue
                val first = q.firstOrNull() ?: continue
                val conn = activeById[connId]
                if (conn == null || !conn.enabled) {
                    dropQueueLocked(connId, DropReason.DISABLED)
                    continue
                }
                val req = first.permissions.mapNotNull(WidgetPermission::named).toSet()
                if (!permissions.hasPermissions(first.sourceId, req) || !permissions.hasPermissions(first.targetId, req)) {
                    dropQueueLocked(connId, DropReason.UNAUTHORIZED)
                }
            }
        }
    }

    fun publish(
        sourceId: String,
        sourcePort: String,
        value: Value,
        currentHop: Int = 0,
        inheritedPermissions: Set<String> = emptySet(),
    ) {
        val nextHop = currentHop + 1
        if (nextHop > maxHops) {
            recordDrop(null, sourceId, sourcePort, null, null, DropReason.HOP_LIMIT)
            return
        }
        val json = runCatching { Json.write(value, maxPayloadBytes) }.getOrNull()
        if (json == null || json.length > maxPayloadBytes) {
            val unbounded = runCatching { Json.write(value, Int.MAX_VALUE) }.getOrNull()
            val reason = if (unbounded == null) DropReason.INVALID_PAYLOAD else DropReason.PAYLOAD_TOO_LARGE
            recordDrop(null, sourceId, sourcePort, null, null, reason)
            return
        }

        val source = synchronized(lock) { endpoints[sourceId] }
        val portSpec = source?.program?.outputs?.firstOrNull { it.name == sourcePort }
        if (portSpec == null) {
            recordDrop(null, sourceId, sourcePort, null, null, DropReason.MISSING_PORT)
            return
        }
        val portType = portSpec.type
        if (portType != null && !value.matchesParamType(portType)) {
            recordDrop(null, sourceId, sourcePort, null, null, DropReason.INVALID_PAYLOAD)
            return
        }

        val effectiveWires = inheritedPermissions + portSpec.requires
        val requiredPerms = effectiveWires.mapNotNull(WidgetPermission::named).toSet()
        if (!permissions.hasPermissions(sourceId, requiredPerms)) {
            recordDrop(null, sourceId, sourcePort, null, null, DropReason.UNAUTHORIZED)
            return
        }

        val outgoing = connections.outgoing(sourceId, sourcePort)
        if (outgoing.isEmpty()) {
            recordDrop(null, sourceId, sourcePort, null, null, DropReason.NO_CONNECTIONS)
            return
        }

        val toDrain = ArrayList<String>()
        for (conn in outgoing) {
            if (!conn.enabled) {
                recordDrop(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.DISABLED)
                continue
            }
            if (!permissions.hasPermissions(conn.targetId, requiredPerms)) {
                recordDrop(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.UNAUTHORIZED)
                continue
            }
            val target = synchronized(lock) { endpoints[conn.targetId] }
            if (target == null) {
                recordDrop(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.RECEIVER_UNAVAILABLE)
                continue
            }
            if (target.isPaused) {
                recordDrop(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.RECEIVER_PAUSED)
                continue
            }
            val targetPortSpec = target.program.inputs.firstOrNull { it.name == conn.targetPort }
            if (targetPortSpec == null) {
                recordDrop(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.MISSING_PORT)
                continue
            }
            val targetPortType = targetPortSpec.type
            if (targetPortType != null && !value.matchesParamType(targetPortType)) {
                recordDrop(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.INVALID_PAYLOAD)
                continue
            }

            synchronized(lock) {
                val q = queues.getOrPut(conn.id) { ArrayDeque() }
                if (q.size >= maxQueueDepth) {
                    recordDropLocked(conn.id, sourceId, sourcePort, conn.targetId, conn.targetPort, DropReason.QUEUE_FULL)
                } else {
                    q.addLast(
                        QueuedEvent(
                            connectionId = conn.id,
                            sourceId = sourceId,
                            sourcePort = sourcePort,
                            targetId = conn.targetId,
                            targetPort = conn.targetPort,
                            value = value,
                            hop = nextHop,
                            permissions = effectiveWires,
                        ),
                    )
                    if (draining.add(conn.id)) toDrain += conn.id
                }
            }
        }

        for (connId in toDrain) {
            drainConnection(connId)
        }
    }

    private fun drainConnection(connectionId: String) {
        try {
            while (true) {
                val next =
                    synchronized(lock) {
                        val q = queues[connectionId]
                        if (q == null || q.isEmpty()) {
                            queues.remove(connectionId)
                            return
                        }
                        q.first()
                    }
                val conn = connections.all().firstOrNull { it.id == connectionId }
                if (conn == null || !conn.enabled) {
                    synchronized(lock) { dropQueueLocked(connectionId, DropReason.DISABLED) }
                    return
                }
                val requiredPerms = next.permissions.mapNotNull(WidgetPermission::named).toSet()
                if (!permissions.hasPermissions(next.sourceId, requiredPerms) || !permissions.hasPermissions(next.targetId, requiredPerms)) {
                    synchronized(lock) { dropQueueLocked(connectionId, DropReason.UNAUTHORIZED) }
                    return
                }
                val target = synchronized(lock) { endpoints[next.targetId] }
                if (target == null) {
                    synchronized(lock) { dropQueueLocked(connectionId, DropReason.RECEIVER_UNAVAILABLE) }
                    return
                }
                if (target.isPaused) {
                    synchronized(lock) { dropQueueLocked(connectionId, DropReason.RECEIVER_PAUSED) }
                    return
                }
                synchronized(lock) {
                    val q = queues[connectionId]
                    if (q != null && q.isNotEmpty() && q.first() === next) q.removeFirst()
                }
                val ok = target.deliverEvent(next.targetPort, next.value, next.hop, next.permissions)
                synchronized(lock) {
                    if (ok) {
                        deliveredCount++
                    } else {
                        recordDropLocked(
                            connectionId,
                            next.sourceId,
                            next.sourcePort,
                            next.targetId,
                            next.targetPort,
                            DropReason.RECEIVER_UNAVAILABLE,
                        )
                    }
                }
            }
        } finally {
            synchronized(lock) { draining.remove(connectionId) }
        }
    }

    fun recentDrops(): List<DropRecord> = synchronized(lock) { drops.toList() }

    fun stats(): Stats =
        synchronized(lock) {
            Stats(
                delivered = deliveredCount,
                dropped = droppedCount,
                dropsByReason = EnumMap(dropCounts),
            )
        }

    private fun dropQueueLocked(
        connectionId: String,
        reason: DropReason,
    ) {
        val q = queues.remove(connectionId) ?: return
        while (q.isNotEmpty()) {
            val item = q.removeFirst()
            recordDropLocked(connectionId, item.sourceId, item.sourcePort, item.targetId, item.targetPort, reason)
        }
    }

    private fun recordDrop(
        connectionId: String?,
        sourceId: String,
        sourcePort: String,
        targetId: String?,
        targetPort: String?,
        reason: DropReason,
    ) {
        synchronized(lock) {
            recordDropLocked(connectionId, sourceId, sourcePort, targetId, targetPort, reason)
        }
    }

    private fun recordDropLocked(
        connectionId: String?,
        sourceId: String,
        sourcePort: String,
        targetId: String?,
        targetPort: String?,
        reason: DropReason,
    ) {
        droppedCount++
        dropCounts[reason] = (dropCounts[reason] ?: 0L) + 1L
        drops.addLast(DropRecord(connectionId, sourceId, sourcePort, targetId, targetPort, reason))
        while (drops.size > MAX_DROP_LOG) drops.removeFirst()
    }

    companion object {
        const val DEFAULT_MAX_PAYLOAD_BYTES = 16_384
        const val DEFAULT_MAX_QUEUE_DEPTH = 32
        const val DEFAULT_MAX_HOPS = 4
        private const val MAX_DROP_LOG = 32
    }
}
