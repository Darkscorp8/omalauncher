package dev.omalauncher.linux

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable

internal data class LinkDigestScan(val digest: String, val watchHealthy: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <Selection : Any, Watch : Closeable> observedLinkDigests(
    selection: Flow<Selection?>,
    openWatch: (() -> Unit) -> Watch,
    read: suspend (Selection, Watch, Boolean) -> LinkDigestScan,
): Flow<String> =
    selection.distinctUntilChanged().flatMapLatest { selected ->
        if (selected == null) {
            flowOf("")
        } else {
            flow {
                val changes = Channel<Unit>(Channel.CONFLATED)
                try {
                    openWatch { changes.trySend(Unit) }.use { watch ->
                        var reconcile = false
                        while (true) {
                            val scan = read(selected, watch, reconcile)
                            emit(scan.digest)
                            if (scan.watchHealthy) {


                                reconcile = withTimeoutOrNull(30_000) { changes.receive() } == null
                                if (!reconcile) delay(2_000)
                            } else {
                                delay(2_000)
                                reconcile = true
                            }


                            changes.tryReceive()
                        }
                    }
                } finally {
                    changes.close()
                }
            }
        }
    }.distinctUntilChanged()
