package dev.omalauncher.widgets.render

internal class TickPacer(
    due: Long,
) {
    var due = due
        private set

    fun restart(now: Long) {
        due = now
    }

    fun ticks(
        now: Long,
        tick: Long,
    ): Boolean {
        val mostEarly = tick / 4
        if (due - now > tick + mostEarly) due = now
        if (now < due - mostEarly) return false
        due = if (now - due > tick) now + tick else due + tick
        return true
    }
}
