package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.system.Lease
import dev.omalauncher.system.Owner
import dev.omalauncher.system.ResourceKind
import dev.omalauncher.system.ResourceLedger
import dev.omalauncher.widgets.lang.WidgetError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

class Streams internal constructor(
    private val scope: CoroutineScope,
    private val resources: ResourceLedger,
    private val linger: Long,
    private val startProcess: (command: String, owner: GuestOwner) -> Process,
    private val kill: (Process) -> Unit,
) {
    constructor(
        proot: Proot,
        scope: CoroutineScope,
        resources: ResourceLedger,
    ) : this(
        scope,
        resources,
        LINGER,
        { command, owner -> proot.process("exec bash -c " + shellQuote(command), owner).start() },
        ::killTree,
    )

    private inner class Entry(
        command: String,
        owner: GuestOwner,
    ) {
        var listeners = 0
        var lease: Lease? = null
        val flow: SharedFlow<String?> = open(command, owner, this)
    }

    private val entries = HashMap<String, Entry>()

    suspend fun collect(
        widgetId: String,
        command: String,
        onLine: suspend (String) -> Unit,
    ) {
        val entry =
            synchronized(entries) {
                entries[command] ?: run {
                    if (entries.size >= MAX) throw WidgetError("at most $MAX different streams run at once")
                    Entry(command, GuestOwner.WidgetStream(widgetId)).also { entries[command] = it }
                }
            }
        synchronized(entries) {
            entry.listeners++
            entry.lease?.claimants(entry.listeners)
        }
        var ended = false
        try {
            entry.flow
                .takeWhile { line ->
                    ended = line == null
                    !ended
                }.collect { onLine(it!!) }
        } finally {
            synchronized(entries) {
                entry.listeners--
                entry.lease?.claimants(entry.listeners)
                if (ended) {
                    if (entries[command] === entry) entries.remove(command)
                } else if (entry.listeners == 0) {
                    scope.launch {
                        delay(linger)
                        synchronized(entries) { if (entry.listeners == 0 && entries[command] === entry) entries.remove(command) }
                    }
                }
            }
        }
    }

    private fun open(
        command: String,
        owner: GuestOwner,
        entry: Entry,
    ): SharedFlow<String?> =
        processLines(
            start = { startProcess(command, owner) },
            started = {
                val lease = resources.open(ResourceKind.STREAM_PROCESS, Owner.SHARED)
                synchronized(entries) {
                    entry.lease = lease
                    lease.claimants(entry.listeners)
                }
            },
            kill = { process ->
                val lease = synchronized(entries) { entry.lease.also { entry.lease = null } }
                try {
                    kill(process)
                } finally {
                    lease?.close()
                }
            },
        ).catch { emit(null) }
            .shareIn(scope, SharingStarted.WhileSubscribed(linger, 0), replay = 1)

    companion object {
        const val MAX = 4
        private const val LINGER = 5000L
    }
}

private const val WAITING_LINES = 64

internal fun processLines(
    kill: (Process) -> Unit = ::killTree,
    started: () -> Unit = {},
    start: () -> Process,
): Flow<String?> =
    callbackFlow<String?> {
        val process = start()
        started()
        launch(Dispatchers.IO) {
            try {
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach { trySend(it) } }
            } catch (e: IOException) {
            } finally {
                trySend(null)
                close()
            }
        }
        awaitClose { kill(process) }
    }.buffer(WAITING_LINES, BufferOverflow.DROP_OLDEST).flowOn(Dispatchers.IO)
