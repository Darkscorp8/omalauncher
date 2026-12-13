package dev.omalauncher.linux

internal class WakeGate {
    private val lock = Object()
    private var open = false

    val isOpen: Boolean get() = synchronized(lock) { open }

    fun set(on: Boolean) {
        synchronized(lock) {
            if (open == on) return
            open = on
            lock.notifyAll()
        }
    }

    fun awaitOpen() {
        synchronized(lock) {
            while (!open) lock.wait()
        }
    }

    fun pause(ms: Long) {
        synchronized(lock) {
            if (open) lock.wait(ms)
        }
    }
}
