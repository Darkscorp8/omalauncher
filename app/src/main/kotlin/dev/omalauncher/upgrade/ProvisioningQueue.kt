package dev.omalauncher.upgrade

import java.util.concurrent.atomic.AtomicLong

internal class ProvisioningQueue {
    private val requested = AtomicLong()
    private val lock = Any()
    private var completed = 0L

    fun sync(allowed: () -> Boolean, apply: () -> Boolean): Boolean {
        val ticket = requested.incrementAndGet()
        return synchronized(lock) {
            if (!allowed()) return@synchronized false
            if (ticket <= completed) return@synchronized true
            val included = requested.get()
            if (!apply()) return@synchronized false
            completed = included
            true
        }
    }

    fun awaitIdle() = synchronized(lock) { Unit }

    fun reset(action: () -> Unit) = synchronized(lock) {
        action()
        completed = 0
    }
}

internal class GuestProvisioningEpoch {
    private val generation = AtomicLong()

    fun linuxChanged(running: Boolean) {
        while (true) {
            val current = generation.get()
            if ((current % 2L != 0L) == running) return
            if (generation.compareAndSet(current, current + 1)) return
        }
    }

    fun token(): Long? = generation.get().takeIf { it % 2L != 0L }

    fun isCurrent(token: Long): Boolean = token % 2L != 0L && generation.get() == token
}
