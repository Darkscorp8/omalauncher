package dev.omalauncher.widgets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal class DependencyProbeQueue<K, S, R : Any>(
    private val scope: CoroutineScope,
    private val probe: suspend (K) -> R?,
    private val accept: (S, R) -> Unit,
) {
    private class Request<K, S>(val key: K, val snapshot: S, val epoch: Long)

    private var epoch = 0L
    private var pending: Request<K, S>? = null
    private var worker: Job? = null

    fun submit(key: K, snapshot: S) {
        pending = Request(key, snapshot, epoch)
        if (worker?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (true) {
                    val request = pending ?: break
                    val result = try {
                        probe(request.key)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    val latest = pending
                    if (latest != null && latest.epoch == request.epoch && latest.key == request.key) {
                        pending = null
                        if (result != null) accept(latest.snapshot, result)
                    }
                }
            } finally {
                if (worker === coroutineContext[Job]) worker = null
            }
        }
        worker = job
        job.start()
    }

    fun invalidate() {
        epoch++
        pending = null
    }
}
