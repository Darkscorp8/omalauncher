package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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

internal data class MediaReading<C, S, D>(val selection: MediaSelection<C, S>, val details: D?)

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

    fun step(event: Boolean): MediaStep<C, S, D> {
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
                dirtyMetadata.set(true)
                wake()
            }
        }

        val playing = backend.playing(sample.state)
        val playbackChanged = previousPlaying != playing
        val publish = event || previousGranted != granted || switched || playbackChanged || playing
        previousGranted = granted
        previousPlaying = playing
        val reading =
            if (publish) {
                val details =
                    if (controller != null && token != null) {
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
                    return MediaStep(MediaReading(MediaSelection(false, null, null), null), 5_000L)
                }
                MediaReading(sample, details)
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
): Flow<MediaReading<C, S, D>> =
    flow {
        coroutineScope {
            val changes = Channel<Unit>(Channel.CONFLATED)
            val access = accessEvents?.let { events -> launch { events.collect { changes.trySend(Unit) } } }
            val monitor = MediaMonitor(backend, clockMs, externalRevision) { changes.trySend(Unit) }
            try {
                var event = true
                while (currentCoroutineContext().isActive) {
                    val step = monitor.step(event)
                    step.reading?.let { emit(it) }
                    event = withTimeoutOrNull(step.nextDelayMs) {
                        changes.receive()
                        true
                    } ?: false
                }
            } finally {
                access?.cancel()
                monitor.close()
                changes.close()
            }
        }
    }
