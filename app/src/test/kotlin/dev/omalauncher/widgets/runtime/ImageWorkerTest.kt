package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageWorkerTest {
    private fun req(
        owner: String = "w1",
        revision: Long = 1L,
        inputIdentity: String = "img:1",
        bytes: ByteArray = byteArrayOf(1, 2, 3),
        maxInputBytes: Long = 1024L,
        maxOutputBytes: Long = 4096L,
        timeoutMs: Long = 2_000L,
    ) = ImageDecodeRequest(
        owner = owner,
        revision = revision,
        inputIdentity = inputIdentity,
        input = ImageInput.Bytes(bytes),
        sample = 1,
        maxInputBytes = maxInputBytes,
        maxOutputBytes = maxOutputBytes,
        timeoutMs = timeoutMs,
    )

    @Test
    fun forcedTerminationRecoversAndNotifiesOwner() =
        runBlocking {
            val quarantined = mutableListOf<String>()
            val primary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome =
                        ImageDecodeOutcome.Failure(
                            request.owner,
                            request.revision,
                            ImageWorkerFailure.DISCONNECTED,
                            crashLike = true,
                        )
                }
            val coordinator =
                ImageDecodeCoordinator(
                    primary = primary,
                    repeatFailureThreshold = 2,
                    onRepeatedFailure = { quarantined += it },
                )

            val first = coordinator.decode(req(owner = "clock", revision = 1L, inputIdentity = "bad:1"))
            val second = coordinator.decode(req(owner = "clock", revision = 2L, inputIdentity = "bad:2"))

            assertEquals(ImageWorkerFailure.DISCONNECTED, (first as ImageDecodeOutcome.Failure).reason)
            assertEquals(ImageWorkerFailure.DISCONNECTED, (second as ImageDecodeOutcome.Failure).reason)
            assertEquals(listOf("clock"), quarantined)
            assertEquals(2L, coordinator.stats().disconnects)
        }

    @Test
    fun oversizedOutputIsRejected() =
        runBlocking {
            val primary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome =
                        ImageDecodeOutcome.Success(
                            request.owner,
                            request.revision,
                            ImageDecodePayload(width = 64, height = 64, byteCount = 64L * 64L * 4L),
                        )
                }
            val coordinator = ImageDecodeCoordinator(primary = primary)

            val outcome = coordinator.decode(req(maxOutputBytes = 1024L))

            assertTrue(outcome is ImageDecodeOutcome.Failure)
            assertEquals(ImageWorkerFailure.OVERSIZED_OUTPUT, (outcome as ImageDecodeOutcome.Failure).reason)
        }

    @Test
    fun oversizedInputIsRejectedBeforeWorker() =
        runBlocking {
            var called = false
            val primary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome {
                        called = true
                        return ImageDecodeOutcome.Success(request.owner, request.revision, ImageDecodePayload(1, 1, 4))
                    }
                }
            val coordinator = ImageDecodeCoordinator(primary = primary)

            val outcome = coordinator.decode(req(bytes = ByteArray(100), maxInputBytes = 16L))

            assertFalse(called)
            assertEquals(ImageWorkerFailure.OVERSIZED_INPUT, (outcome as ImageDecodeOutcome.Failure).reason)
        }

    @Test
    fun cancellationDuringReplyDiscardsResult() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val primary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome {
                        started.complete(Unit)
                        release.await()
                        return ImageDecodeOutcome.Success(request.owner, request.revision, ImageDecodePayload(4, 4, 64))
                    }
                }
            val coordinator = ImageDecodeCoordinator(primary = primary)
            val rev = coordinator.nextRevision("w1", "slot")

            val job = async { coordinator.decode(req(owner = "w1", revision = rev), slotKey = "slot") }
            started.await()
            coordinator.cancelOwner("w1")
            release.complete(Unit)

            val outcome = job.await()
            assertEquals(ImageWorkerFailure.STALE_REVISION, (outcome as ImageDecodeOutcome.Failure).reason)
            assertEquals(1L, coordinator.stats().discardedStale)
        }

    @Test
    fun failingInputIsBlockedOnSubsequentRestartsAndCircuitBoundsRestarts() =
        runBlocking {
            var now = 1_000L
            var calls = 0
            val primary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome {
                        calls++
                        return ImageDecodeOutcome.Failure(
                            request.owner,
                            request.revision,
                            ImageWorkerFailure.DISCONNECTED,
                            crashLike = true,
                        )
                    }
                }
            val coordinator =
                ImageDecodeCoordinator(
                    primary = primary,
                    maxRestartsInWindow = 2,
                    restartWindowMs = 10_000L,
                    clockMs = { now },
                )

            val firstCrash = coordinator.decode(req(owner = "w1", revision = 1L, inputIdentity = "poison"))
            val replayBlocked = coordinator.decode(req(owner = "w1", revision = 2L, inputIdentity = "poison"))
            assertEquals(ImageWorkerFailure.DISCONNECTED, (firstCrash as ImageDecodeOutcome.Failure).reason)
            assertEquals(ImageWorkerFailure.INVALID_IMAGE, (replayBlocked as ImageDecodeOutcome.Failure).reason)
            assertEquals(1, calls)
            assertTrue(coordinator.isInputBlocked("poison"))

            now += 100L
            val secondCrash = coordinator.decode(req(owner = "w1", revision = 3L, inputIdentity = "poison2"))
            val circuitOpen = coordinator.decode(req(owner = "w1", revision = 4L, inputIdentity = "good"))
            assertEquals(ImageWorkerFailure.DISCONNECTED, (secondCrash as ImageDecodeOutcome.Failure).reason)
            assertEquals(ImageWorkerFailure.CIRCUIT_OPEN, (circuitOpen as ImageDecodeOutcome.Failure).reason)
            assertEquals(2, calls)
            assertEquals(1L, coordinator.stats().circuitOpens)

            now += 20_000L
            coordinator.decode(req(owner = "w1", revision = 5L, inputIdentity = "good2"))
            assertEquals(3, calls)
        }

    @Test
    fun lostPermissionBeforeOrDuringReplyRejectsDecode() =
        runBlocking {
            var allowed = true
            var calls = 0
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val primary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome {
                        calls++
                        started.complete(Unit)
                        release.await()
                        return ImageDecodeOutcome.Success(request.owner, request.revision, ImageDecodePayload(4, 4, 64))
                    }
                }
            val coordinator = ImageDecodeCoordinator(primary = primary)

            val revokedMidFlight =
                async {
                    coordinator.decode(req(owner = "w1", revision = 1L), allow = { allowed })
                }
            started.await()
            allowed = false
            release.complete(Unit)

            assertEquals(ImageWorkerFailure.PERMISSION_DENIED, (revokedMidFlight.await() as ImageDecodeOutcome.Failure).reason)
            val deniedBefore = coordinator.decode(req(owner = "w1", revision = 2L), allow = { allowed })
            assertEquals(ImageWorkerFailure.PERMISSION_DENIED, (deniedBefore as ImageDecodeOutcome.Failure).reason)
            assertEquals(1, calls)
        }

    @Test
    fun timeoutRecoversAndFallbackRunsOnlyWhenPrimaryUnavailable() =
        runBlocking {
            var fallbackCalls = 0
            val hangingPrimary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome {
                        delay(500L)
                        return ImageDecodeOutcome.Success(request.owner, request.revision, ImageDecodePayload(2, 2, 16))
                    }
                }
            val fallback =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome {
                        fallbackCalls++
                        return ImageDecodeOutcome.Success(request.owner, request.revision, ImageDecodePayload(2, 2, 16))
                    }
                }
            val timeoutCoordinator = ImageDecodeCoordinator(primary = hangingPrimary, fallback = fallback)
            val timedOut = timeoutCoordinator.decode(req(timeoutMs = 20L))
            assertEquals(ImageWorkerFailure.TIMEOUT, (timedOut as ImageDecodeOutcome.Failure).reason)
            assertEquals(0, fallbackCalls)

            val unavailablePrimary =
                object : ImageWorkerTransport {
                    override suspend fun decode(
                        request: ImageDecodeRequest,
                        isCancelled: () -> Boolean,
                    ): ImageDecodeOutcome = ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.UNAVAILABLE)
                }
            val fallbackCoordinator = ImageDecodeCoordinator(primary = unavailablePrimary, fallback = fallback)
            val ok = fallbackCoordinator.decode(req())
            assertTrue(ok is ImageDecodeOutcome.Success)
            assertEquals(1, fallbackCalls)
            assertEquals(1L, fallbackCoordinator.stats().fallbackUses)
        }
}
