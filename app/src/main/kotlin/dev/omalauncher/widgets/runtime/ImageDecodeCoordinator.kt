package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.withTimeoutOrNull
import java.util.ArrayDeque

data class ImageWorkerStats(
    val requests: Long,
    val successes: Long,
    val failures: Long,
    val discardedStale: Long,
    val cancelled: Long,
    val disconnects: Long,
    val timeouts: Long,
    val circuitOpens: Long,
    val fallbackUses: Long,
    val blockedInputs: Int,
)

class ImageDecodeCoordinator(
    private val primary: ImageWorkerTransport,
    private val fallback: ImageWorkerTransport? = null,
    private val maxRestartsInWindow: Int = ImageWorkerLimits.MAX_RESTARTS_IN_WINDOW,
    private val restartWindowMs: Long = ImageWorkerLimits.RESTART_WINDOW_MS,
    private val repeatFailureThreshold: Int = ImageWorkerLimits.REPEAT_FAILURE_THRESHOLD,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val onRepeatedFailure: (String) -> Unit = {},
) {
    private val lock = Any()
    private val latestRevisions = HashMap<Pair<String, String>, Long>()
    private val ownerRevisions = HashMap<String, Long>()
    private val ownerFailures = HashMap<String, Int>()
    private val blockedInputs = LinkedHashSet<String>()
    private val restartTimes = ArrayDeque<Long>()
    private var circuitOpenUntilMs = 0L

    private var requests = 0L
    private var successes = 0L
    private var failures = 0L
    private var discardedStale = 0L
    private var cancelled = 0L
    private var disconnects = 0L
    private var timeouts = 0L
    private var circuitOpens = 0L
    private var fallbackUses = 0L

    fun nextRevision(
        owner: String,
        slotKey: String = "",
    ): Long =
        synchronized(lock) {
            val next = (ownerRevisions[owner] ?: 0L) + 1L
            ownerRevisions[owner] = next
            latestRevisions[owner to slotKey] = next
            next
        }

    fun cancelOwner(owner: String) {
        synchronized(lock) {
            val next = (ownerRevisions[owner] ?: 0L) + 1L
            ownerRevisions[owner] = next
            val keys = latestRevisions.keys.filter { it.first == owner }
            for (k in keys) latestRevisions[k] = next
        }
        primary.cancelOwner(owner)
        fallback?.cancelOwner(owner)
    }

    fun isInputBlocked(inputIdentity: String): Boolean = synchronized(lock) { inputIdentity in blockedInputs }

    fun stats(): ImageWorkerStats =
        synchronized(lock) {
            ImageWorkerStats(
                requests = requests,
                successes = successes,
                failures = failures,
                discardedStale = discardedStale,
                cancelled = cancelled,
                disconnects = disconnects,
                timeouts = timeouts,
                circuitOpens = circuitOpens,
                fallbackUses = fallbackUses,
                blockedInputs = blockedInputs.size,
            )
        }

    suspend fun decode(
        request: ImageDecodeRequest,
        slotKey: String = request.inputIdentity,
        allow: () -> Boolean = { true },
        isCancelled: () -> Boolean = { false },
    ): ImageDecodeOutcome {
        val owner = request.owner
        val revision = request.revision

        synchronized(lock) {
            requests++
            val slot = owner to slotKey
            val current = latestRevisions[slot] ?: 0L
            if (revision < current) {
                discardedStale++
                return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.STALE_REVISION)
            }
            latestRevisions[slot] = revision
            ownerRevisions[owner] = maxOf(ownerRevisions[owner] ?: 0L, revision)
            if (request.inputIdentity in blockedInputs) {
                failures++
                return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.INVALID_IMAGE)
            }
        }

        if (!allow()) {
            synchronized(lock) { failures++ }
            return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.PERMISSION_DENIED)
        }
        if (isCancelled() || isStale(owner, slotKey, revision)) {
            synchronized(lock) {
                if (isCancelled()) cancelled++ else discardedStale++
            }
            return ImageDecodeOutcome.Failure(
                owner,
                revision,
                if (isCancelled()) ImageWorkerFailure.CANCELLED else ImageWorkerFailure.STALE_REVISION,
            )
        }

        val input = request.input
        if (input is ImageInput.Bytes && input.data.size.toLong() > request.maxInputBytes) {
            synchronized(lock) { failures++ }
            return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.OVERSIZED_INPUT)
        }

        val now = clockMs()
        val circuitOpen = synchronized(lock) { now < circuitOpenUntilMs }
        if (circuitOpen) {
            synchronized(lock) { failures++ }
            return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.CIRCUIT_OPEN)
        }

        val combinedCancel = { isCancelled() || isStale(owner, slotKey, revision) || !allow() }
        val rawOutcome = executeWithTimeout(primary, request, combinedCancel)
        val outcome =
            if (rawOutcome is ImageDecodeOutcome.Failure && rawOutcome.reason == ImageWorkerFailure.UNAVAILABLE && fallback != null) {
                synchronized(lock) { fallbackUses++ }
                executeWithTimeout(fallback, request, combinedCancel)
            } else {
                rawOutcome
            }

        return finalizeOutcome(request, slotKey, outcome, allow, isCancelled)
    }

    private suspend fun executeWithTimeout(
        transport: ImageWorkerTransport,
        request: ImageDecodeRequest,
        isCancelled: () -> Boolean,
    ): ImageDecodeOutcome {
        val timeout = request.timeoutMs
        if (timeout <= 0L) return transport.decode(request, isCancelled)
        return withTimeoutOrNull(timeout) { transport.decode(request, isCancelled) }
            ?: ImageDecodeOutcome.Failure(
                owner = request.owner,
                revision = request.revision,
                reason = ImageWorkerFailure.TIMEOUT,
                crashLike = true,
            )
    }

    private fun finalizeOutcome(
        request: ImageDecodeRequest,
        slotKey: String,
        outcome: ImageDecodeOutcome,
        allow: () -> Boolean,
        isCancelled: () -> Boolean,
    ): ImageDecodeOutcome {
        val owner = request.owner
        val revision = request.revision

        if (!allow()) {
            recycleOutcome(outcome)
            synchronized(lock) { failures++ }
            return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.PERMISSION_DENIED)
        }
        if (isCancelled()) {
            recycleOutcome(outcome)
            synchronized(lock) { cancelled++ }
            return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.CANCELLED)
        }
        if (isStale(owner, slotKey, revision)) {
            recycleOutcome(outcome)
            synchronized(lock) { discardedStale++ }
            return ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.STALE_REVISION)
        }

        return when (outcome) {
            is ImageDecodeOutcome.Success -> {
                val payload = outcome.payload
                val expectedBytes = 4L * payload.width * payload.height
                if (payload.width <= 0 || payload.height <= 0 || payload.byteCount <= 0L) {
                    recycleOutcome(outcome)
                    synchronized(lock) { failures++ }
                    ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.INVALID_IMAGE)
                } else if (payload.byteCount > request.maxOutputBytes || expectedBytes > request.maxOutputBytes) {
                    recycleOutcome(outcome)
                    synchronized(lock) { failures++ }
                    ImageDecodeOutcome.Failure(owner, revision, ImageWorkerFailure.OVERSIZED_OUTPUT)
                } else {
                    synchronized(lock) {
                        successes++
                        ownerFailures.remove(owner)
                    }
                    outcome
                }
            }
            is ImageDecodeOutcome.Failure -> {
                val quarantine = recordFailure(request, outcome)
                if (quarantine) onRepeatedFailure(owner)
                outcome
            }
        }
    }

    private fun recordFailure(
        request: ImageDecodeRequest,
        outcome: ImageDecodeOutcome.Failure,
    ): Boolean {
        val owner = request.owner
        val now = clockMs()
        return synchronized(lock) {
            failures++
            when (outcome.reason) {
                ImageWorkerFailure.DISCONNECTED -> disconnects++
                ImageWorkerFailure.TIMEOUT -> timeouts++
                else -> {}
            }
            if (outcome.crashLike) {
                if (blockedInputs.size >= MAX_BLOCKED_INPUTS) {
                    val oldest = blockedInputs.firstOrNull()
                    if (oldest != null) blockedInputs.remove(oldest)
                }
                blockedInputs.add(request.inputIdentity)

                while (restartTimes.isNotEmpty() && now - restartTimes.first() > restartWindowMs) {
                    restartTimes.removeFirst()
                }
                restartTimes.addLast(now)
                if (restartTimes.size >= maxRestartsInWindow) {
                    circuitOpenUntilMs = now + restartWindowMs
                    circuitOpens++
                }
            }
            val count = (ownerFailures[owner] ?: 0) + 1
            ownerFailures[owner] = count
            count >= repeatFailureThreshold
        }
    }

    private fun isStale(
        owner: String,
        slotKey: String,
        revision: Long,
    ): Boolean =
        synchronized(lock) {
            val slotRev = latestRevisions[owner to slotKey] ?: 0L
            val ownerRev = ownerRevisions[owner] ?: 0L
            revision < slotRev || (slotKey.isEmpty() && revision < ownerRev)
        }

    private fun recycleOutcome(outcome: ImageDecodeOutcome) {
        if (outcome is ImageDecodeOutcome.Success) {
            outcome.payload.bitmap?.recycle()
        }
    }

    fun close() {
        primary.close()
        fallback?.close()
    }

    private companion object {
        private const val MAX_BLOCKED_INPUTS = 128
    }
}
