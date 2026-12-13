package dev.omalauncher.system

import android.os.Trace

internal inline fun <T> traced(
    name: String,
    block: () -> T,
): T {
    Trace.beginSection(name)
    try {
        return block()
    } finally {
        Trace.endSection()
    }
}
