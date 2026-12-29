package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal fun <T> notificationSnapshots(
    changes: List<Flow<Any>>,
    read: suspend () -> T,
): Flow<T> =
    flow {
        coroutineScope {
            val pending = Channel<Unit>(Channel.CONFLATED)
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    coroutineScope {
                        changes.forEach { source ->
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                source.collect { pending.trySend(Unit) }
                            }
                        }
                    }
                } finally {
                    pending.close()
                }
            }
            try {
                for (signal in pending) emit(read())
            } finally {
                watch.cancel()
                pending.close()
            }
        }
    }.distinctUntilChanged()
