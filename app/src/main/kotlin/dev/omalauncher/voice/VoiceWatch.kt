package dev.omalauncher.voice

import androidx.annotation.MainThread

@MainThread
internal class VoiceWatch(
    private val needed: () -> Boolean,
    private val post: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val tick: () -> Unit,
) {
    private var active: Runnable? = null

    fun update() {
        if (!needed()) {
            stop()
            return
        }
        if (active != null) return
        val callback =
            object : Runnable {
                override fun run() {
                    if (active !== this) return
                    if (!needed()) {
                        stop()
                        return
                    }
                    tick()
                    if (active === this) {
                        if (needed()) post(this, INTERVAL_MS) else stop()
                    }
                }
            }
        active = callback
        post(callback, INTERVAL_MS)
    }

    fun stop() {
        val callback = active ?: return
        active = null
        remove(callback)
    }

    private companion object {
        const val INTERVAL_MS = 1000L
    }
}
