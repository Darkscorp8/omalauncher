package dev.omalauncher.linux

class LinuxRequests {
    class Request(
        val run: () -> Unit,
        val dropped: () -> Unit,
    )

    private val waiting = ArrayList<Request>()

    val size get() = waiting.size

    fun add(request: Request) {
        waiting += request
    }

    fun ready() {
        val due = waiting.toList()
        waiting.clear()
        due.forEach { it.run() }
    }

    fun drop() {
        val gone = waiting.toList()
        waiting.clear()
        gone.forEach { it.dropped() }
    }
}
