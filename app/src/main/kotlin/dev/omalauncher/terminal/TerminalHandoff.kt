package dev.omalauncher.terminal

import java.security.SecureRandom

enum class TerminalBackend {
    WAYLAND,
    BUILT_IN,
}

sealed interface TerminalHost {
    data class Tile(
        val tileId: String,
    ) : TerminalHost

    data class Window(
        val windowId: String,
        val displayId: Int = 0,
        val splitScreen: Boolean = false,
    ) : TerminalHost

    data class Bubble(
        val windowId: String,
    ) : TerminalHost
}

data class TerminalSessionRecord(
    val id: String,
    val backend: TerminalBackend,
    val name: String,
    val fontSize: Double?,
    val originTileId: String?,
    val host: TerminalHost,
    val pendingDestination: TerminalHost? = null,
    val pendingAttemptId: Long? = null,
    val generation: Long = 1L,
    val inputOwner: TerminalHost? = null,
    val alive: Boolean = true,
    val hasTransferred: Boolean = false,
)

data class TransferTicket(
    val sessionId: String,
    val fromHost: TerminalHost,
    val toHost: TerminalHost,
    val expectedGeneration: Long,
    val attemptId: Long = 0L,
)

class TerminalHandoff(
    private val processToken: String = randomProcessToken(),
) {
    private val lock = Any()
    private val waylandSessions = LinkedHashMap<String, TerminalSessionRecord>()
    private val builtInSessions = LinkedHashMap<String, TerminalSessionRecord>()
    private var nextSeq = 1L
    private var nextAttemptId = 1L
    private var activeInputSessionId: String? = null

    private fun storeFor(backend: TerminalBackend): LinkedHashMap<String, TerminalSessionRecord> =
        when (backend) {
            TerminalBackend.WAYLAND -> waylandSessions
            TerminalBackend.BUILT_IN -> builtInSessions
        }

    private fun findRecord(id: String): Pair<LinkedHashMap<String, TerminalSessionRecord>, TerminalSessionRecord>? {
        waylandSessions[id]?.let { return waylandSessions to it }
        builtInSessions[id]?.let { return builtInSessions to it }
        return null
    }

    fun register(
        backend: TerminalBackend,
        name: String,
        fontSize: Double?,
        initialHost: TerminalHost,
        originTileId: String? = (initialHost as? TerminalHost.Tile)?.tileId,
    ): TerminalSessionRecord =
        synchronized(lock) {
            val id = "th-$processToken-${nextSeq++}"
            val record =
                TerminalSessionRecord(
                    id = id,
                    backend = backend,
                    name = name,
                    fontSize = fontSize,
                    originTileId = originTileId,
                    host = initialHost,
                )
            storeFor(backend)[id] = record
            record
        }

    operator fun get(id: String?): TerminalSessionRecord? =
        if (id == null) null else synchronized(lock) { findRecord(id)?.second }

    fun sessions(backend: TerminalBackend? = null): List<TerminalSessionRecord> =
        synchronized(lock) {
            when (backend) {
                TerminalBackend.WAYLAND -> waylandSessions.values.toList()
                TerminalBackend.BUILT_IN -> builtInSessions.values.toList()
                null -> waylandSessions.values.toList() + builtInSessions.values.toList()
            }
        }

    fun updateMeta(
        id: String,
        name: String? = null,
        fontSize: Double? = null,
    ) {
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return
            store[id] =
                record.copy(
                    name = name ?: record.name,
                    fontSize = fontSize ?: record.fontSize,
                )
        }
    }

    fun beginTransfer(
        id: String,
        toHost: TerminalHost,
        isDestinationAvailable: (TerminalHost) -> Boolean = { true },
    ): TransferTicket? =
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return null
            if (!record.alive) return null
            if (record.pendingDestination != null) return null
            if (record.host == toHost) return null
            if (!isDestinationAvailable(toHost)) return null
            val attemptId = nextAttemptId++
            store[id] = record.copy(pendingDestination = toHost, pendingAttemptId = attemptId)
            TransferTicket(
                sessionId = id,
                fromHost = record.host,
                toHost = toHost,
                expectedGeneration = record.generation,
                attemptId = attemptId,
            )
        }

    fun commitTransfer(ticket: TransferTicket): TerminalSessionRecord? =
        synchronized(lock) {
            val (store, record) = findRecord(ticket.sessionId) ?: return null
            if (!record.alive) return null
            if (record.generation != ticket.expectedGeneration) return null
            if (record.pendingDestination != ticket.toHost) return null
            if (record.pendingAttemptId != ticket.attemptId) return null
            if (activeInputSessionId == ticket.sessionId) activeInputSessionId = null
            val updated =
                record.copy(
                    host = ticket.toHost,
                    pendingDestination = null,
                    pendingAttemptId = null,
                    generation = record.generation + 1L,
                    inputOwner = null,
                    hasTransferred = true,
                )
            store[ticket.sessionId] = updated
            updated
        }

    fun rollbackTransfer(ticket: TransferTicket): TerminalSessionRecord? =
        synchronized(lock) {
            val (store, record) = findRecord(ticket.sessionId) ?: return null
            if (record.generation != ticket.expectedGeneration) return record
            if (record.pendingDestination != ticket.toHost) return record
            if (record.pendingAttemptId != ticket.attemptId) return record
            val updated = record.copy(pendingDestination = null, pendingAttemptId = null)
            store[ticket.sessionId] = updated
            updated
        }

    fun claimInput(
        id: String,
        host: TerminalHost,
    ): Boolean =
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return false
            if (!record.alive || record.pendingDestination != null || record.host != host) return false
            val previousId = activeInputSessionId
            if (previousId != null && previousId != id) {
                findRecord(previousId)?.let { (prevStore, prevRecord) ->
                    prevStore[previousId] = prevRecord.copy(inputOwner = null)
                }
            }
            activeInputSessionId = id
            store[id] = record.copy(inputOwner = host)
            true
        }

    fun releaseInput(
        id: String,
        host: TerminalHost? = null,
    ) {
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return
            if (host != null && record.inputOwner != host) return
            if (activeInputSessionId == id) activeInputSessionId = null
            store[id] = record.copy(inputOwner = null)
        }
    }

    fun activeInput(): Pair<String, TerminalHost>? =
        synchronized(lock) {
            val id = activeInputSessionId ?: return null
            val record = findRecord(id)?.second ?: return null
            val owner = record.inputOwner ?: return null
            id to owner
        }

    fun shouldCloseOnHostDestroy(
        id: String,
        host: TerminalHost,
        hostGeneration: Long,
    ): Boolean =
        synchronized(lock) {
            val record = findRecord(id)?.second ?: return false
            if (!record.alive) return false
            if (record.generation != hostGeneration) return false
            if (record.pendingDestination != null) return false
            if (record.host != host) return false
            true
        }

    fun shouldCloseOnTileStop(id: String): Boolean =
        synchronized(lock) {
            val record = findRecord(id)?.second ?: return true
            if (!record.alive) return true
            if (record.pendingDestination != null) return false
            if (!record.hasTransferred) return true
            record.host is TerminalHost.Tile
        }

    fun detachOrigin(id: String) {
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return
            if (record.originTileId == null) return
            store[id] = record.copy(originTileId = null)
        }
    }

    fun onDisplayRemoved(
        displayId: Int,
        fallbackDisplayId: Int = 0,
    ): List<Pair<TerminalSessionRecord, TerminalHost>> =
        synchronized(lock) {
            if (displayId == fallbackDisplayId) return emptyList()
            val moves = ArrayList<Pair<TerminalSessionRecord, TerminalHost>>()
            for (store in listOf(waylandSessions, builtInSessions)) {
                for ((id, record) in store.entries.toList()) {
                    if (!record.alive) continue
                    val target = record.pendingDestination ?: record.host
                    if (target is TerminalHost.Window && target.displayId == displayId) {
                        val fallbackHost =
                            record.originTileId?.let { TerminalHost.Tile(it) }
                                ?: target.copy(displayId = fallbackDisplayId, splitScreen = false)
                        if (record.pendingDestination != null) {
                            store[id] = record.copy(pendingDestination = null)
                        }
                        moves += store.getValue(id) to fallbackHost
                    }
                }
            }
            moves
        }

    fun markExited(
        id: String,
        expectedGeneration: Long? = null,
    ): Boolean =
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return false
            if (expectedGeneration != null && record.generation != expectedGeneration) return false
            if (activeInputSessionId == id) activeInputSessionId = null
            store[id] =
                record.copy(
                    alive = false,
                    pendingDestination = null,
                    inputOwner = null,
                )
            true
        }

    fun revive(id: String) {
        synchronized(lock) {
            val (store, record) = findRecord(id) ?: return
            store[id] = record.copy(alive = true)
        }
    }

    fun close(id: String) {
        synchronized(lock) {
            val (store, _) = findRecord(id) ?: return
            if (activeInputSessionId == id) activeInputSessionId = null
            store.remove(id)
        }
    }

    fun onLinuxStopped() {
        synchronized(lock) {
            activeInputSessionId = null
            waylandSessions.clear()
            builtInSessions.clear()
        }
    }

    companion object {
        private val random = SecureRandom()

        private fun randomProcessToken(): String =
            java.lang.Long.toUnsignedString(random.nextLong(), 36).take(8)
    }
}
