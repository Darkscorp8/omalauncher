package dev.omalauncher.linux

internal class AudioRunGate {
    private val lock = Object()

    @Volatile
    private var generation = 0L

    fun start() {
        synchronized(lock) {
            if (generation % 2 == 0L) {
                generation++
                lock.notifyAll()
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            if (generation % 2 != 0L) {
                generation++
                lock.notifyAll()
            }
        }
    }

    fun awaitRunning(): Long =
        synchronized(lock) {
            while (generation % 2 == 0L) lock.wait()
            generation
        }

    fun isCurrent(run: Long): Boolean = run % 2 != 0L && generation == run

    fun retryAfter(run: Long, delayMs: Long): Boolean =
        synchronized(lock) {
            val deadline = System.nanoTime() + delayMs * 1_000_000
            while (isCurrent(run)) {
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0L) return@synchronized true
                lock.wait((remainingNanos + 999_999) / 1_000_000)
            }
            false
        }
}
