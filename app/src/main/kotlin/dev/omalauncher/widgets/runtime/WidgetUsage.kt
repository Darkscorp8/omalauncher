package dev.omalauncher.widgets.runtime

class WidgetUsage {
    var refreshes = 0L
        private set

    var refreshNanos = 0L
        private set

    var guestRuns = 0L
        private set

    var triggerRuns = 0L
        private set

    var triggerNanos = 0L
        private set

    var frameRuns = 0L
        private set

    var frameNanos = 0L
        private set

    var heldRuns = 0L
        private set

    internal fun refreshed(nanos: Long) {
        refreshes++
        refreshNanos += nanos
    }

    internal fun guestRan() {
        guestRuns++
    }

    internal fun triggered(nanos: Long) {
        triggerRuns++
        triggerNanos += nanos
    }

    internal fun framed(nanos: Long) {
        frameRuns++
        frameNanos += nanos
    }

    internal fun held() {
        heldRuns++
    }
}
