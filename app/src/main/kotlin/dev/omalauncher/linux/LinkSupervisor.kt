package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

internal fun updateLinkAuthorization(
    linux: Boolean,
    wanted: Boolean,
    publish: () -> Boolean,
    setWanted: (Boolean) -> Unit,
) {
    if (!linux || !wanted) setWanted(false)
    val authorized = linux && publish()
    if (linux && wanted) setWanted(authorized)
}

internal class LinkSupervisor<P : Any>(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val clockMs: () -> Long,
    private val start: suspend () -> P,
    private val run: suspend (P, () -> Unit) -> Int,
    private val kill: suspend (P) -> Unit,
    private val awaitExit: suspend (P) -> Unit,
    private val failure: (Exception) -> Unit,
    private val retry: (Int, Long) -> Unit,
) {
    private data class Desired(val generation: Long, val wanted: Boolean)

    private class Attempt<P>(val id: Long, val desire: Desired) {
        var process: P? = null
        var killing: CompletableDeferred<Unit>? = null
        var finished = false
    }

    private data class Kill<P>(val process: P, val done: CompletableDeferred<Unit>)

    private val lock = Any()
    private val desired = MutableStateFlow(Desired(0, false))
    private val idle = MutableStateFlow(true)
    private val advertised = MutableStateFlow<Long?>(null)
    val announcement = advertised.asStateFlow()
    private var active: Attempt<P>? = null
    private var launched = false
    private var nextId = 0L

    fun setWanted(wanted: Boolean) {
        var request: Kill<P>? = null
        var startWorker = false
        synchronized(lock) {
            val previous = desired.value
            if (previous.wanted == wanted) return
            desired.value = Desired(previous.generation + 1, wanted)
            if (!wanted) {
                advertised.value = null
                request = active?.takeUnless { it.finished }?.let(::claimKill)
            } else if (!launched) {
                launched = true
                startWorker = true
            }
        }
        request?.let {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable + dispatcher) { performKill(it) } }
        }
        if (startWorker) scope.launch(dispatcher) { supervise() }
    }

    suspend fun awaitStopped(timeoutMs: Long): Boolean {
        if (desired.value.wanted) return false
        return withTimeoutOrNull(timeoutMs) {
            idle.first { it }
            synchronized(lock) { !desired.value.wanted && active == null }
        } ?: false
    }

    private fun claimKill(attempt: Attempt<P>): Kill<P>? {
        val process = attempt.process ?: return null
        if (attempt.killing != null) return null
        val done = CompletableDeferred<Unit>()
        attempt.killing = done
        return Kill(process, done)
    }

    private suspend fun performKill(request: Kill<P>) {
        try {
            kill(request.process)
        } catch (e: Exception) {
            failure(e)
        } finally {
            request.done.complete(Unit)
        }
    }

    private fun ready(attempt: Attempt<P>) {
        synchronized(lock) {
            if (active === attempt && desired.value == attempt.desire && attempt.killing == null && !attempt.finished && attempt.process != null) {
                advertised.value = attempt.id
            }
        }
    }

    private suspend fun supervise() {
        var backoff = INITIAL_BACKOFF_MS
        var previousGeneration = -1L
        while (currentCoroutineContext().isActive) {
            val desire = desired.first { it.wanted }
            val attempt =
                synchronized(lock) {
                    if (desired.value != desire) {
                        null
                    } else {
                        Attempt<P>(++nextId, desire).also { active = it; idle.value = false }
                    }
                } ?: continue
            if (previousGeneration != desire.generation) {
                previousGeneration = desire.generation
                backoff = INITIAL_BACKOFF_MS
            }
            val started = clockMs()
            var code = -1
            var exited = false
            try {
                val process = start()
                val stale =
                    synchronized(lock) {
                        attempt.process = process
                        if (desired.value == desire) {
                            null
                        } else {
                            claimKill(attempt)
                        }
                    }
                if (stale != null) {
                    withContext(NonCancellable) { performKill(stale) }
                } else if (desired.value == desire) {
                    code = run(process) { ready(attempt) }
                    exited = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (desired.value == desire) failure(e)
            } finally {
                val requested =
                    synchronized(lock) {
                        attempt.finished = true
                        if (advertised.value == attempt.id) advertised.value = null
                        if (!exited) claimKill(attempt) else null
                    }
                withContext(NonCancellable) {
                    requested?.let { performKill(it) }
                    val pending = synchronized(lock) { attempt.killing }
                    pending?.await()
                    if (!exited) {
                        attempt.process?.let {
                            try {
                                awaitExit(it)
                            } catch (e: Exception) {
                                failure(e)
                                throw e
                            }
                        }
                    }
                    synchronized(lock) { release(attempt) }
                }
            }
            if (desired.value != desire) continue
            if (clockMs() - started > MAX_BACKOFF_MS) backoff = INITIAL_BACKOFF_MS
            retry(code, backoff)
            withTimeoutOrNull(backoff) { desired.first { it != desire } }
            if (desired.value == desire) backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private fun release(attempt: Attempt<P>) {
        if (active === attempt) {
            active = null
            idle.value = true
        }
    }

    companion object {
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 60_000L
    }
}
