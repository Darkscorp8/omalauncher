package dev.omalauncher.linux

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalCoroutinesApi::class)
internal fun linkDigests(active: Flow<Boolean>, read: suspend () -> String): Flow<String> =
    active.distinctUntilChanged().flatMapLatest { enabled ->
        if (enabled) {
            flow {
                while (true) {
                    emit(read())
                    delay(2_000L)
                }
            }
        } else {
            flowOf("")
        }
    }.distinctUntilChanged()
