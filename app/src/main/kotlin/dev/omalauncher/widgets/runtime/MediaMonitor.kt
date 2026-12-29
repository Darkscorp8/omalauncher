package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

internal interface MediaBackend<C : Any, S : Any, K : Any, D : Any> {
    fun granted(): Boolean

    fun active(): List<C>?

    fun state(controller: C): S?

    fun playing(state: S?): Boolean

    fun token(controller: C): K

    fun details(controller: C): D

    fun reusable(details: D): Boolean = true

    fun listenSessions(changed: () -> Unit): AutoCloseable?

    fun listenController(controller: C, changed: () -> Unit, metadataChanged: () -> Unit): AutoCloseable?
}

internal data class MediaSelection<C, S>(val granted: Boolean, val controller: C?, val state: S?)

internal data class MediaReading<C, S, D>(val selection: MediaSelection<C, S>, val details: D?, val detailsEpoch: Long? = 0L)

internal data class MediaDemand(val fullSubscribers: Int = 0, val epoch: Long = 0L) {
    val detailsEpoch: Long? get() = epoch.takeIf { fullSubscribers > 0 }

    fun join() = copy(fullSubscribers = fullSubscribers + 1, epoch = if (fullSubscribers == 0) epoch + 1 else epoch)

    fun leave() = copy(fullSubscribers = fullSubscribers - 1)
}

internal data class MediaUpdate<V : Any>(val playback: V, val full: V?, val detailsEpoch: Long?)

internal class MediaFeeds<V : Any>(
    scope: CoroutineScope,
    source: (StateFlow<MediaDemand>) -> Flow<MediaUpdate<V>>,
) {
    private val demand = MutableStateFlow(MediaDemand())
    private val shared = source(demand).conflate().shareIn(scope, SharingStarted.WhileSubscribed(0, 0), replay = 1)

    fun full(): Flow<V> =
        flow {
            val epoch = demand.updateAndGet { it.join() }.epoch
            try {
                shared.collect { update ->
                    if (update.detailsEpoch == epoch) update.full?.let { emit(it) }
                }
            } finally {
                demand.update { it.leave() }
            }
        }.distinctUntilChanged()

    fun playback(): Flow<V> = shared.map { it.playback }.distinctUntilChanged()
}

internal data class MediaStep<C, S, D>(val reading: MediaReading<C, S, D>?, val nextDelayMs: Long)

internal fun <C : Any, S : Any, K : Any, D : Any> sampleMedia(
    backend: MediaBackend<C, S, K, D>,
    granted: Boolean = backend.granted(),
): MediaSelection<C, S> {
    if (!granted) return MediaSelection(false, null, null)
    val controllers = backend.active() ?: return MediaSelection(backend.granted(), null, null)
    var first: MediaSelection<C, S>? = null
    for (controller in controllers) {
        val state = backend.state(controller)
        val candidate = MediaSelection(true, controller, state)
        if (backend.playing(state)) return candidate
        if (first == null) first = candidate
    }
    return first ?: MediaSelection(true, null, null)
}

internal class MediaMonitor<C : Any, S : Any, K : Any, D : Any>(
    private val backend: MediaBackend<C, S, K, D>,
    private val clockMs: () -> Long,
    private val externalRevision: () -> Long = { 0L },
    private val wake: () -> Unit,
) : AutoCloseable {
    private data class Cached<K, D>(val token: K, val at: Long, val revision: Long, val details: D)

    private var cached: Cached<K, D>? = null
    private var selected: K? = null
    private var listSubscription: AutoCloseable? = null
    private var mediaSubscription: AutoCloseable? = null
    private var previousGranted: Boolean? = null
    private var previousPlaying = false
    private val dirtyMetadata = AtomicBoolean(true)
    private val detailsWanted = AtomicBoolean(true)
    private var previousDetailsEpoch: Long? = null

    fun step(event: Boolean, detailsEpoch: Long? = 0L): MediaStep<C, S, D> {
        detailsWanted.set(detailsEpoch != null)
        val demandChanged = previousDetailsEpoch != detailsEpoch
        if (demandChanged) {
            previousDetailsEpoch = detailsEpoch
            dirtyMetadata.set(true)
            cached = null
        }
        val initialGranted = backend.granted()
        if (!initialGranted) {
            unlisten()
        } else if (listSubscription == null) {
            listSubscription = backend.listenSessions {
                dirtyMetadata.set(true)
                wake()
            }
        }

        val sample = sampleMedia(backend, initialGranted)
        val granted = sample.granted
        if (!granted && initialGranted) unlisten()
        val controller = sample.controller
        val token = controller?.let(backend::token)
        val switched = selected != token
        if (switched) {
            mediaSubscription?.close()
            mediaSubscription = null
            selected = token
            cached = null
        }
        if (controller != null && mediaSubscription == null) {
            dirtyMetadata.set(true)
            mediaSubscription = backend.listenController(controller, wake) {
                if (detailsWanted.get()) {
                    dirtyMetadata.set(true)
                    wake()
                }
            }
        }

        val playing = backend.playing(sample.state)
        val playbackChanged = previousPlaying != playing
        val publish = event || demandChanged || previousGranted != granted || switched || playbackChanged || (playing && detailsEpoch != null)
        previousGranted = granted
        previousPlaying = playing
        val reading =
            if (publish) {
                val details =
                    if (detailsEpoch != null && controller != null && token != null) {
                        val now = clockMs()
                        val dirty = dirtyMetadata.getAndSet(false) || playbackChanged || (!playing && event)
                        val revision = externalRevision()
                        val existing = cached
                        if (
                            mediaSubscription != null && !dirty && existing?.token == token && existing.revision == revision &&
                            now >= existing.at && now - existing.at < DETAILS_MAX_AGE_MS
                        ) {
                            existing.details
                        } else {
                            backend.details(controller).also { cached = if (backend.reusable(it)) Cached(token, now, revision, it) else null }
                        }
                    } else {
                        cached = null
                        null
                    }
                if (details != null && !backend.reusable(details) && !backend.granted()) {
                    unlisten()
                    previousGranted = false
                    previousPlaying = false
                    return MediaStep(MediaReading(MediaSelection(false, null, null), null, detailsEpoch), 5_000L)
                }
                MediaReading(sample, details, detailsEpoch)
            } else {
                null
            }
        return MediaStep(reading, if (playing) 1_000L else 5_000L)
    }

    private fun unlisten() {
        try {
            mediaSubscription?.close()
        } finally {
            mediaSubscription = null
            try {
                listSubscription?.close()
            } finally {
                listSubscription = null
                selected = null
                cached = null
                dirtyMetadata.set(true)
            }
        }
    }

    override fun close() = unlisten()

    companion object {
        private const val DETAILS_MAX_AGE_MS = 5_000L
    }
}

internal fun <C : Any, S : Any, K : Any, D : Any> mediaReadings(
    backend: MediaBackend<C, S, K, D>,
    clockMs: () -> Long,
    externalRevision: () -> Long = { 0L },
    accessEvents: Flow<Unit>? = null,
    demand: StateFlow<MediaDemand>? = null,
): Flow<MediaReading<C, S, D>> =
    flow {
        coroutineScope {
            val changes = Channel<Unit>(Channel.CONFLATED)
            val access = accessEvents?.let { events -> launch { events.collect { changes.trySend(Unit) } } }
            val demandChanges = demand?.let { state ->
                launch(start = CoroutineStart.UNDISPATCHED) {
                    state.map { it.detailsEpoch }.distinctUntilChanged().drop(1).collect { changes.trySend(Unit) }
                }
            }
            val monitor = MediaMonitor(backend, clockMs, externalRevision) { changes.trySend(Unit) }
            try {
                var event = true
                while (currentCoroutineContext().isActive) {
                    val step = monitor.step(event, if (demand == null) 0L else demand.value.detailsEpoch)
                    step.reading?.let { emit(it) }
                    event = withTimeoutOrNull(step.nextDelayMs) {
                        changes.receive()
                        true
                    } ?: false
                }
            } finally {
                access?.cancel()
                demandChanges?.cancel()
                monitor.close()
                changes.close()
            }
        }
    }
