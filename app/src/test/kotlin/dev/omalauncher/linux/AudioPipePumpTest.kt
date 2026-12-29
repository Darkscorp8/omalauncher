package dev.omalauncher.linux

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AudioPipePumpTest {
    private class Source(vararg reads: Any) : AudioPipeSource {
        val inputs = ArrayDeque(reads.toList())
        var valid = true
        var closed = 0
        var readCount = 0

        override fun matchesPath(): Boolean = valid

        override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
            readCount++
            return when (val item = inputs.removeFirst()) {
                is Int -> item
                is ByteArray -> {
                    check(item.size <= count)
                    item.copyInto(buffer, offset)
                    item.size
                }
                else -> error("unexpected input")
            }
        }

        override fun close() { closed++ }
    }

    private class Session(
        private val open: () -> AudioPipeSource?,
        private val waiting: (AudioPipeSource?, Int) -> AudioPipeReady,
    ) : AudioPipeSession {
        var signals = 0
        var drains = 0

        override fun signal() { signals++ }

        override fun drainSignals() { drains++ }

        override fun openSource(): AudioPipeSource? = open()

        override fun poll(source: AudioPipeSource?, timeoutMs: Int): AudioPipeReady = waiting(source, timeoutMs)

        override fun close() = Unit
    }

    @Test
    fun partialFramesPreservedAcrossReadsAndDrainOnHup() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        val src = Source(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6, 7, 8), byteArrayOf(9, 10, 11, 12), 0)
        var opened = false
        val output = ArrayList<Byte>()
        val session = Session(
            open = {
                if (opened) {
                    gate.stop()
                    null
                } else {
                    opened = true
                    src
                }
            },
            waiting = { source, _ ->
                check(source === src)
                AudioPipeReady(data = true, terminal = true)
            },
        )
        gate.start()
        AudioPipePump(gate, events, 4, 8).transfer(gate.awaitRunning(), session) { b, n -> repeat(n) { output += b[it] } }
        assertArrayEquals(ByteArray(12) { (it + 1).toByte() }, output.toByteArray())
        assertEquals(4, src.readCount)
        assertEquals(1, src.closed)
    }

    @Test
    fun replacementDropsOnlyOldIncompleteFrame() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        val old = Source(byteArrayOf(1, 2, 3))
        val replacement = Source(byteArrayOf(4, 5, 6, 7), 0)
        val sources = ArrayDeque(listOf(old, replacement))
        val output = ArrayList<Byte>()
        val session = Session(
            open = { if (sources.isEmpty()) { gate.stop(); null } else sources.removeFirst() },
            waiting = { source, _ ->
                if (source === old && old.readCount == 1) {
                    old.valid = false
                    events.signal()
                    AudioPipeReady(wake = true, data = true)
                } else AudioPipeReady(data = true)
            },
        )
        gate.start()
        AudioPipePump(gate, events, 4, 8).transfer(gate.awaitRunning(), session) { b, n -> repeat(n) { output += b[it] } }
        assertArrayEquals(byteArrayOf(4, 5, 6, 7), output.toByteArray())
        assertEquals(1, old.closed)
        assertEquals(1, replacement.closed)
        assertEquals(1, old.readCount)
    }

    @Test
    fun immediateEmptyHupHasBoundedBackoff() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        val src = Source(PIPE_READ_AGAIN)
        val session = Session(open = { src }, waiting = { source, timeout ->
            if (source == null) {
                assertTrue(timeout >= 100)
                gate.stop()
            }
            AudioPipeReady(terminal = true)
        })
        gate.start()
        AudioPipePump(gate, events, 4, 8).transfer(gate.awaitRunning(), session) { _, _ -> error("unexpected PCM") }
        assertEquals(1, src.readCount)
        assertEquals(1, src.closed)
    }

    @Test
    fun interruptedHupReadRetainsBufferedPcmAndBoundsRetries() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        val src = Source(PIPE_READ_INTERRUPTED, PIPE_READ_INTERRUPTED, PIPE_READ_INTERRUPTED, byteArrayOf(1, 2, 3, 4), 0)
        var opened = false
        var backoffs = 0
        val output = ArrayList<Byte>()
        val session = Session(
            open = {
                if (opened) {
                    gate.stop()
                    null
                } else {
                    opened = true
                    src
                }
            },
            waiting = { source, timeout ->
                if (source == null) {
                    backoffs++
                    assertTrue(timeout >= 100)
                    assertEquals(0, src.closed)
                    AudioPipeReady()
                } else AudioPipeReady(data = true, terminal = true)
            },
        )
        gate.start()
        AudioPipePump(gate, events, 4, 8).transfer(gate.awaitRunning(), session) { b, n -> repeat(n) { output += b[it] } }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), output.toByteArray())
        assertEquals(1, backoffs)
        assertEquals(5, src.readCount)
        assertEquals(1, src.closed)
    }

    @Test
    fun watchdogRevalidatesQuietStaleInodeEvenWithoutEvent() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        val stale = Source()
        var now = 0L
        var opened = false
        val session = Session(
            open = {
                if (opened) {
                    gate.stop()
                    null
                } else {
                    opened = true
                    stale
                }
            },
            waiting = { source, timeout ->
                now += timeout * 1_000_000L
                if (source != null) stale.valid = false
                AudioPipeReady()
            },
        )
        gate.start()
        AudioPipePump(gate, events, 4, 8, nowNanos = { now }).transfer(gate.awaitRunning(), session) { _, _ -> error("unexpected PCM") }
        assertEquals(0, stale.readCount)
        assertEquals(1, stale.closed)
    }

    @Test
    fun missingFifoUsesWakeWaitAndNoOpenAfterStop() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        var opens = 0
        val session = Session(
            open = { opens++; null },
            waiting = { source, timeout ->
                assertEquals(null, source)
                assertTrue(timeout >= 100)
                gate.stop()
                events.signal()
                AudioPipeReady(wake = true)
            },
        )
        gate.start()
        AudioPipePump(gate, events, 4, 8).transfer(gate.awaitRunning(), session) { _, _ -> error("unexpected PCM") }
        assertEquals(1, opens)
    }

    @Test
    fun rapidStopRestartWakesOldReaderWithoutEmittingOldBytes() {
        val gate = AudioRunGate()
        val events = AudioPipeEvents()
        val src = Source(byteArrayOf(1, 2, 3, 4))
        val polling = CountDownLatch(1)
        val wakes = LinkedBlockingQueue<Unit>()
        val session = object : AudioPipeSession {
            override fun signal() { wakes.add(Unit) }
            override fun drainSignals() { wakes.clear() }
            override fun openSource() = src
            override fun poll(source: AudioPipeSource?, timeoutMs: Int): AudioPipeReady {
                polling.countDown()
                check(wakes.poll(2, TimeUnit.SECONDS) != null)
                return AudioPipeReady(wake = true, data = true)
            }
            override fun close() = Unit
        }
        gate.start()
        val oldRun = gate.awaitRunning()
        val task = FutureTask(Callable {
            AudioPipePump(gate, events, 4, 8).transfer(oldRun, session) { _, _ -> error("old PCM emitted") }
        })
        val worker = thread(isDaemon = true) { task.run() }
        try {
            assertTrue(polling.await(2, TimeUnit.SECONDS))
            gate.stop()
            gate.start()
            events.signal()
            task.get(2, TimeUnit.SECONDS)
            assertFalse(gate.isCurrent(oldRun))
            assertEquals(1, src.closed)
            assertEquals(0, src.readCount)
            events.signal()
            assertTrue(wakes.isEmpty())
        } finally {
            gate.stop()
            events.signal()
            worker.interrupt()
        }
    }
}
