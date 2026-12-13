package dev.omalauncher.system

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

suspend fun <T> blockingIo(
    abort: () -> Unit,
    block: () -> T,
): T =
    supervisorScope {
        val work = async(Dispatchers.IO) { block() }
        try {
            work.await()
        } catch (e: CancellationException) {
            abort()
            throw e
        }
    }
