package dev.omalauncher.system

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun <S, T> captureStableDiagnostic(
    snapshot: () -> S,
    probe: suspend (S) -> T,
    stillCurrent: (S) -> Boolean,
    io: CoroutineDispatcher = Dispatchers.IO,
): Pair<S, T>? {
    repeat(3) {
        val seed = snapshot()
        val inspected = withContext(io) { probe(seed) }
        if (stillCurrent(seed)) return seed to inspected
    }
    return null
}
