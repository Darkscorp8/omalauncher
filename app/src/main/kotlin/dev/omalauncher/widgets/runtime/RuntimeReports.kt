package dev.omalauncher.widgets.runtime

internal class RuntimeReports(private val maxActive: Int = 49) {
    private val lock = Any()
    private val published = HashSet<String>()

    init {
        require(maxActive >= 0)
    }

    internal val active: Int get() = synchronized(lock) { published.size }

    fun report(redact: () -> String, emit: (String) -> Unit) {
        synchronized(lock) {
            if (published.size >= maxActive) return
            val message = redact()
            if (published.add(message)) emit(message)
        }
    }

    fun retract(redact: () -> String, emit: (String) -> Unit) {
        synchronized(lock) {
            if (published.isEmpty()) return
            val message = redact()
            if (published.remove(message)) emit(message)
        }
    }
}
