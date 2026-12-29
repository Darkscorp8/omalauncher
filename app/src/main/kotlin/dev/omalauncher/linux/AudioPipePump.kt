package dev.omalauncher.linux

internal data class AudioPipeReady(
    val wake: Boolean = false,
    val data: Boolean = false,
    val terminal: Boolean = false,
)

internal const val PIPE_READ_AGAIN = -1
internal const val PIPE_READ_INTERRUPTED = -2

internal interface AudioPipeSource : AutoCloseable {
    fun matchesPath(): Boolean

    fun read(buffer: ByteArray, offset: Int, count: Int): Int
}

internal interface AudioPipeSession : AutoCloseable {
    fun signal()

    fun drainSignals()

    fun openSource(): AudioPipeSource?

    fun poll(source: AudioPipeSource?, timeoutMs: Int): AudioPipeReady
}

internal class AudioPipeEvents {
    private val lock = Any()
    private var wake: (() -> Unit)? = null

    @Volatile
    var revision = 0L
        private set

    fun attach(signal: () -> Unit) {
        synchronized(lock) {
            check(wake == null)
            wake = signal
        }
    }

    fun detach() {
        synchronized(lock) { wake = null }
    }

    fun signal() {
        synchronized(lock) {
            revision++
            wake?.invoke()
        }
    }
}

internal class AudioPipePump(
    private val gate: AudioRunGate,
    private val events: AudioPipeEvents,
    private val frameBytes: Int,
    chunkBytes: Int,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val buffer = ByteArray(chunkBytes)

    init {
        require(frameBytes > 0 && chunkBytes >= frameBytes && chunkBytes % frameBytes == 0)
    }

    fun transfer(
        run: Long,
        session: AudioPipeSession,
        emit: (ByteArray, Int) -> Unit,
    ) {
        events.attach(session::signal)
        try {
            while (gate.isCurrent(run)) {
                session.drainSignals()
                val openingRevision = events.revision
                if (!gate.isCurrent(run)) break
                val source = session.openSource()
                if (source == null) {
                    if (gate.isCurrent(run) && events.revision == openingRevision) {
                        session.poll(null, MISSING_MS)
                    }
                    continue
                }
                val received = source.use { transferSource(run, session, source, openingRevision, emit) }
                if (!received && gate.isCurrent(run) && events.revision == openingRevision) {
                    session.poll(null, EMPTY_RETRY_MS)
                }
            }
        } finally {
            events.detach()
        }
    }

    private fun transferSource(
        run: Long,
        session: AudioPipeSession,
        source: AudioPipeSource,
        openingRevision: Long,
        emit: (ByteArray, Int) -> Unit,
    ): Boolean {
        var tail = 0
        var received = false
        var interrupts = 0
        var revision = openingRevision
        var checked = nowNanos()
        while (gate.isCurrent(run)) {
            val ready = session.poll(source, WATCHDOG_MS)
            if (!gate.isCurrent(run)) break
            if (ready.wake) session.drainSignals()
            val currentRevision = events.revision
            val now = nowNanos()
            if (ready.wake || currentRevision != revision || now - checked >= WATCHDOG_MS * 1_000_000L) {
                if (!source.matchesPath()) break
                revision = currentRevision
                checked = now
            }
            if (!gate.isCurrent(run) || (!ready.data && !ready.terminal)) continue
            val n = source.read(buffer, tail, buffer.size - tail)
            if (!gate.isCurrent(run)) break
            if (n == PIPE_READ_INTERRUPTED) {
                if (++interrupts >= 3) {
                    session.poll(null, EMPTY_RETRY_MS)
                    interrupts = 0
                }
                continue
            }
            interrupts = 0
            if (n == 0 || (n == PIPE_READ_AGAIN && ready.terminal)) break
            if (n == PIPE_READ_AGAIN) continue
            check(n in 1..buffer.size - tail)
            val afterReadRevision = events.revision
            if (afterReadRevision != revision) {
                if (!source.matchesPath()) break
                revision = afterReadRevision
                checked = nowNanos()
            }
            received = true
            val bytes = tail + n
            val complete = bytes - bytes % frameBytes
            if (complete > 0 && gate.isCurrent(run)) emit(buffer, complete)
            tail = bytes - complete
            if (tail > 0) buffer.copyInto(buffer, 0, complete, bytes)
        }
        return received
    }

    companion object {
        private const val MISSING_MS = 500
        private const val EMPTY_RETRY_MS = 250
        private const val WATCHDOG_MS = 30_000
    }
}
