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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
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
        val lifetime = SupervisorJob(scope.coroutineContext[Job])
        val childScope = CoroutineScope(scope.coroutineContext + lifetime)
        val closed = CompletableDeferred<Unit>()
        var listeners = 0
        var lease: Lease? = null
        var expiry: Job? = null
        var closing = false
        var ended = false
        val flow: SharedFlow<String?> = open(command, owner, this)
    }

    private val entries = HashMap<String, Entry>()

    private fun create(command: String, widgetId: String): Entry {
        val entry = Entry(command, GuestOwner.WidgetStream(widgetId))
        entries[command] = entry
        entry.lifetime.invokeOnCompletion {
            val expiry =
                synchronized(entries) {
                    if (entries[command] === entry) entries.remove(command)
                    entry.expiry.also { entry.expiry = null }
                }
            expiry?.cancel()
            entry.closed.complete(Unit)
        }
        return entry
    }

    private suspend fun claim(widgetId: String, command: String): Entry {
        while (true) {
            val closed =
                synchronized(entries) {
                    if (!scope.isActive) throw CancellationException("streams stopped")
                    val existing = entries[command]
                    if (existing?.closing == true) return@synchronized existing.closed
                    if (existing == null && entries.size >= MAX) {
                        return@synchronized entries.values.firstOrNull { it.closing }?.closed
                            ?: throw WidgetError("at most $MAX different streams run at once")
                    }
                    val entry = existing ?: create(command, widgetId)
                    if (!entry.lifetime.isActive) throw CancellationException("streams stopped")
                    entry.expiry?.cancel()
                    entry.expiry = null
                    entry.listeners++
                    entry.lease?.claimants(entry.listeners)
                    return entry
                }
            if (withTimeoutOrNull(CLOSE_WAIT_MS) { closed.await(); true } != true) {
                throw WidgetError("a previous stream is still closing")
            }
        }
    }

    private fun closeEntry(entry: Entry): Job {
        entry.closing = true
        entry.expiry?.cancel()
        entry.expiry = null
        return entry.lifetime
    }

    private fun expire(command: String, entry: Entry) {
        check(entry.expiry == null)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(linger)
            val stop =
                synchronized(entries) {
                    if (entries[command] !== entry || entry.expiry !== coroutineContext[Job] || entry.listeners != 0 || entry.closing) {
                        null
                    } else {
                        entry.expiry = null
                        closeEntry(entry)
                    }
                }
            stop?.cancel()
        }
        entry.expiry = job
        job.start()
    }

    suspend fun collect(
        widgetId: String,
        command: String,
        onLine: suspend (String) -> Unit,
    ) {
        val entry = claim(widgetId, command)
        var ended = false
        try {
            entry.flow
                .takeWhile { line ->
                    ended = line == null
                    !ended
                }.collect { onLine(it!!) }
        } finally {
            val stop =
                synchronized(entries) {
                    entry.listeners--
                    entry.lease?.claimants(entry.listeners)
                    if (ended) entry.ended = true
                    if (entry.listeners != 0 || entry.closing || entries[command] !== entry) {
                        null
                    } else if (entry.ended || !scope.isActive) {
                        closeEntry(entry)
                    } else {
                        expire(command, entry)
                        null
                    }
                }
            stop?.cancel()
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
            .shareIn(entry.childScope, SharingStarted.Lazily, replay = 1)

    companion object {
        const val MAX = 4
        private const val LINGER = 5000L
        private const val CLOSE_WAIT_MS = 10_000L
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
        try {
            started()
        } catch (failure: Throwable) {
            try {
                kill(process)
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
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
