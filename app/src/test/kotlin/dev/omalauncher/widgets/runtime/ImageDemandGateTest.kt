package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageDemandGateTest {
    @Test fun queuedAndRunningDrawsOnlyAdmitOneJob() {
        val gate = ImageDemandGate()
        val ticket = checkNotNull(gate.begin("image", 0))
        repeat(1000) {
            assertNull(gate.begin("image", it.toLong()))
            assertNull(gate.begin("image", it.toLong(), recheck = true))
        }
        assertTrue(gate.pending("image"))
        assertFalse(gate.complete(ticket, true, false, true, 1000))
        assertFalse(gate.pending("image"))
        assertNotNull(gate.begin("image", 1000))
    }

    @Test fun failedUpgradeRetainsDemandWithoutRecursiveRetryAndRecheckRecovers() {
        val gate = ImageDemandGate()
        val first = checkNotNull(gate.begin("large", 0))
        assertFalse(gate.complete(first, false, true, true, 100))
        repeat(1000) { assertNull(gate.begin("large", 100 + it.toLong())) }
        val changed = checkNotNull(gate.begin("large", 200, recheck = true))
        assertFalse(gate.complete(changed, true, false, true, 201))
        assertNotNull(gate.begin("large", 201))
    }

    @Test fun higherDemandDuringSuccessfulLoadCanRequestOneFollowup() {
        val gate = ImageDemandGate()
        val first = checkNotNull(gate.begin("image", 0))
        assertTrue(gate.complete(first, true, true, true, 1))
        val followup = checkNotNull(gate.begin("image", 1))
        gate.finish(first)
        assertTrue(gate.pending("image"))
        assertFalse(gate.complete(followup, true, false, true, 2))
        assertFalse(gate.pending("image"))
    }

    @Test fun failedDrawDemandCanRetryAfterCooldownAndAdmissionRefusalDoesNotStick() {
        val gate = ImageDemandGate()
        val first = checkNotNull(gate.begin("image", 0))
        assertFalse(gate.complete(first, false, true, true, 10))
        assertNull(gate.begin("image", 1009))
        val afterCooldown = checkNotNull(gate.begin("image", 1010))
        assertFalse(gate.complete(afterCooldown, false, true, false, 1011))
        assertNotNull(gate.begin("image", 1011))
    }

    @Test fun canceledOrForgottenTicketsCannotRemoveNewRequests() {
        val gate = ImageDemandGate()
        val canceled = checkNotNull(gate.begin("a", 0))
        gate.finish(canceled)
        val replacement = checkNotNull(gate.begin("a", 1))
        gate.finish(canceled)
        assertTrue(gate.pending("a"))
        gate.forget("a")
        val next = checkNotNull(gate.begin("a", 2))
        assertFalse(gate.complete(replacement, true, true, true, 3))
        assertTrue(gate.pending("a"))
        gate.clear()
        assertFalse(gate.complete(next, false, true, true, 4))
        assertNotNull(gate.begin("a", 4))
    }
    @Test fun distinctDynamicDemandAndFailureHistoryAreBounded() {
        val gate = ImageDemandGate(maxPending = 2, maxFailures = 2)
        val a = checkNotNull(gate.begin("a", 0))
        val b = checkNotNull(gate.begin("b", 0))
        repeat(1000) { assertNull(gate.begin("dynamic" + it, 0)) }
        gate.complete(a, false, true, true, 1)
        gate.complete(b, false, true, true, 1)
        val c = checkNotNull(gate.begin("c", 1))
        gate.complete(c, false, true, true, 2)
        assertNotNull(gate.begin("a", 2))
        assertNull(gate.begin("b", 2))
        assertNull(gate.begin("c", 2))
    }
}
