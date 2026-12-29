package dev.omalauncher.linux

internal class ProcShimActivity(private val setActive: (Boolean) -> Unit) {
    private var linux = false
    private var screens = 0
    private var active = false

    fun linuxChanged(running: Boolean) {
        linux = running
        reconcile()
    }

    fun screenStarted() {
        screens++
        reconcile()
    }

    fun screenStopped() {
        screens = (screens - 1).coerceAtLeast(0)
        reconcile()
    }

    private fun reconcile() {
        val next = linux && screens > 0
        if (next != active) {
            active = next
            setActive(next)
        }
    }
}
