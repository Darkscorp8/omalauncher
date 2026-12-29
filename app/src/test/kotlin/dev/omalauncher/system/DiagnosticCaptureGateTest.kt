package dev.omalauncher.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticCaptureGateTest {
    @Test
    fun changedMainIdentityRejectsDelayedWorkerResultAndRecaptures() = runTest {
        var identity = "old"
        val first = CompletableDeferred<Unit>()
        val attempts = ArrayList<String>()
        val task = async {
            captureStableDiagnostic(
                snapshot = { identity },
                probe = { seed ->
                    attempts += seed
                    if (seed == "old") first.await()
                    "result for $seed"
                },
                stillCurrent = { it == identity },
                io = StandardTestDispatcher(testScheduler),
            )
        }
        runCurrent()
        assertFalse(task.isCompleted)
        identity = "new"
        first.complete(Unit)
        assertEquals("new" to "result for new", task.await())
        assertEquals(listOf("old", "new"), attempts)
    }

    @Test
    fun repeatedChangesAreBoundedAndNeverReturnAnUnverifiedResult() = runTest {
        var identity = 0
        val captured = captureStableDiagnostic(
            snapshot = { identity },
            probe = { identity++; it },
            stillCurrent = { it == identity },
            io = StandardTestDispatcher(testScheduler),
        )
        assertNull(captured)
        assertEquals(3, identity)
    }

    @Test
    fun cancellationBeforeWorkerCompletionNeverPublishesAnOldSnapshot() = runTest {
        val gate = CompletableDeferred<Unit>()
        var checks = 0
        val task = async {
            captureStableDiagnostic(
                snapshot = { "old" },
                probe = { gate.await(); "result" },
                stillCurrent = { checks++; true },
                io = StandardTestDispatcher(testScheduler),
            )
        }
        runCurrent()
        task.cancelAndJoin()
        gate.complete(Unit)
        runCurrent()
        assertEquals(0, checks)
    }
}
