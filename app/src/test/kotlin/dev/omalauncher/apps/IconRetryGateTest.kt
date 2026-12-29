package dev.omalauncher.apps

import org.junit.Assert.*
import org.junit.Test

class IconRetryGateTest {
    @Test
    fun firstVisibleFailureGetsOneAutomaticRetryWithoutLaunchingApp() {
        val retry = IconRetryGate(retryMs = 100, cooldownMs = 1000)
        val queue = IconWorkQueue<String>()
        queue.offer("icon", "metadata initially missing", true)
        val first = queue.take()!!
        assertTrue(queue.rendered(first))
        assertTrue(queue.publish(first))
        retry.failed(first.key, first.demand, 0)
        assertFalse(retry.allowed("icon", 99))
        assertEquals(100L, retry.nextAutomatic())
        assertTrue(retry.due(99).isEmpty())
        val due = retry.due(100)
        assertEquals(listOf("icon"), due)
        assertNull(retry.nextAutomatic())
        queue.offer(due.single(), "metadata now present", true)
        val second = queue.take()!!
        assertEquals("metadata now present", second.value)
        assertTrue(queue.rendered(second))
        assertTrue(queue.publish(second))
        retry.clear(second.key)
        assertTrue(retry.allowed("icon", 101))
    }

    @Test
    fun persistentFailureDoesNotRetryInALoop() {
        val retry = IconRetryGate(retryMs = 100, cooldownMs = 1000)
        retry.failed("broken", true, 0)
        assertEquals(listOf("broken"), retry.due(100))
        retry.failed("broken", true, 100)
        assertNull(retry.nextAutomatic())
        assertFalse(retry.allowed("broken", 1099))
        assertTrue(retry.allowed("broken", 1100))
        assertTrue(retry.due(9000).isEmpty())
    }

    @Test
    fun speculativeFailureNeverBlocksFirstDemand() {
        val retry = IconRetryGate()
        retry.failed("p", false, 0)
        assertNull(retry.nextAutomatic())
        assertTrue(retry.allowed("p", 1))
        retry.failed("p", true, 1)
        assertEquals(1001L, retry.nextAutomatic())
    }

    @Test
    fun listingChangePreservesFailedDemandButNotSpeculation() {
        val retry = IconRetryGate()
        retry.failed("loading", true, 0)
        retry.failed("speculative", false, 0)
        retry.failed("other", true, 0)
        assertEquals(setOf("loading"), retry.demanded(setOf("loading", "speculative")))
        val requested = retry.demanded()
        retry.clear()
        assertEquals(setOf("loading", "other"), requested)
        assertTrue(retry.allowed("loading", 0))
        assertNull(retry.nextAutomatic())
    }

    @Test
    fun removedOrSupersededRequestDoesNotRetry() {
        val retry = IconRetryGate()
        retry.failed("app", true, 0)
        retry.clear("app")
        assertTrue(retry.due(5000).isEmpty())
        retry.failed("app", true, 5000)
        retry.requested("app")
        assertTrue(retry.due(8000).isEmpty())
    }
}
