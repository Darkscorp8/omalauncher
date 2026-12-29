package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class FontWorkGate(slots: Int = 2) {
    private val permits = Semaphore(slots)

    suspend fun <T> run(load: suspend () -> T): T = permits.withPermit { load() }
}

internal class FontRequestQueue<T>(
    private val work: FontWorkGate,
    private val maxSources: Int,
    private val load: suspend (String) -> T,
    private val settled: (String, Result<T>) -> Unit,
    private val exhausted: () -> Unit,
    private val retryDelay: (Throwable) -> Long? = { null },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    init { require(maxSources > 0) }

    private class Entry {
        var job: Job? = null
        var done = false
        var retryAt: Long? = null
    }

    private val entries = HashMap<String, Entry>()
    private var closed = false
    private var warned = false
    private var warning: Job? = null
    var scope: CoroutineScope? = null

    fun request(src: String) {
        val currentScope = scope?.takeIf { it.isActive } ?: return
        if (closed) return
        val prior = entries[src]
        if (prior != null) {
            val retryAt = prior.retryAt
            if (!prior.done || retryAt == null || clock() < retryAt) return
        } else if (entries.size >= maxSources) {
            if (!warned) {
                warned = true
                warning = currentScope.launch { if (!closed && warned) exhausted() }
            }
            return
        }
        val entry = Entry()
        entries[src] = entry
        val job =
            currentScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result =
                        try {
                            Result.success(work.run { load(src) })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Result.failure(e)
                        }
                    if (!closed && entries[src] === entry) {
                        entry.done = true
                        entry.retryAt = result.exceptionOrNull()?.let(retryDelay)?.let { clock() + it }
                        settled(src, result)
                    }
                } finally {
                    if (entries[src] === entry) {
                        entry.job = null
                        if (!entry.done) entries.remove(src)
                    }
                }
            }
        entry.job = job
        if (!job.start() && entries[src] === entry) entries.remove(src)
    }

    fun invalidate(match: (String) -> Boolean): Boolean {
        val gone = entries.keys.filter(match)
        for (key in gone) entries.remove(key)?.job?.cancel()
        val clearWarning = gone.isNotEmpty() && warned
        if (clearWarning) {
            warned = false
            warning?.cancel()
            warning = null
        }
        return clearWarning
    }

    fun close() {
        closed = true
        scope = null
        invalidate { true }
        warning?.cancel()
        warning = null
    }
}
