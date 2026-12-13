package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis

class WakeGateTest {
    @Test
    fun aClosedGateParksItsWaiterWithoutATimer() {
        val gate = WakeGate()
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val waiter = thread(isDaemon = true) {
            gate.awaitOpen()
            done.set(true)
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (waiter.state != Thread.State.WAITING && System.currentTimeMillis() < deadline) Thread.sleep(5)
        Thread.sleep(200)
        assertEquals(Thread.State.WAITING, waiter.state)
        gate.set(true)
        waiter.join(5_000)
        assertTrue(done.get())
    }

    @Test
    fun pauseReturnsAtOnceWhenTheGateIsClosed() {
        val gate = WakeGate()
        val took = measureTimeMillis { gate.pause(60_000) }
        assertTrue("took $took ms", took < 5_000)
    }

    @Test
    fun closingTheGateEndsAPause() {
        val gate = WakeGate()
        gate.set(true)
        val waiter = thread(isDaemon = true) { gate.pause(60_000) }
        Thread.sleep(100)
        gate.set(false)
        waiter.join(5_000)
        assertEquals(Thread.State.TERMINATED, waiter.state)
    }

    @Test
    fun reportsItsState() {
        val gate = WakeGate()
        assertEquals(false, gate.isOpen)
        gate.set(true)
        assertEquals(true, gate.isOpen)
        gate.set(false)
        assertEquals(false, gate.isOpen)
    }
}
