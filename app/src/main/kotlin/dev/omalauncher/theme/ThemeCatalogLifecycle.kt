package dev.omalauncher.theme

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ThemeCatalogLifecycle<T>(
    private val scope: CoroutineScope,
    private val scan: suspend () -> List<T>,
    private val publish: (List<T>) -> Unit,
    private val settled: () -> Unit,
    private val failed: (Throwable) -> Unit,
) {
    private val ready = CompletableDeferred<Throwable?>()
    private val refreshing = Mutex()
    private var requested = 0L
    private var published = 0L
    private var started = false

    suspend fun start(
        picked: () -> String,
        selected: suspend (String) -> T?,
        restore: suspend (T?) -> Unit,
    ) {
        check(!started)
        started = true
        try {
            while (true) {
                val name = picked()
                val theme = selected(name)
                if (name != picked()) continue
                restore(theme)
                break
            }
        } catch (e: Throwable) {
            finish(e)
            throw e
        }
        scope.launch {
            try {
                refreshNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                finish(e)
            }
        }.invokeOnCompletion { if (!ready.isCompleted) finish(it) }
    }

    private fun finish(error: Throwable?) {
        if (error != null && error !is CancellationException) failed(error)
        settled()
        ready.complete(error)
    }

    suspend fun awaitReady() {
        ready.await()
    }

    suspend fun awaitStartupSuccess() {
        ready.await()?.let { throw it }
    }

    suspend fun refresh() {
        awaitReady()
        refreshNow()
    }

    private suspend fun refreshNow() {
        val ticket = ++requested
        refreshing.withLock {
            while (published < ticket) {
                val generation = requested
                val inventory = scan()
                if (generation == requested) {
                    publish(inventory)
                    published = generation
                }
            }
        }
    }
}
