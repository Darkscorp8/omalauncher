package dev.omalauncher.widgets

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceReadsTest {
    private val file = File("widget.owl")

    @Test fun oneReadServesTheClassificationAndTheCompile() {
        var reads = 0
        val sources = SourceReads(length = { 10 }, stamp = { 5 }, bytes = { reads++; "app".toByteArray() })
        assertEquals("app", String(sources.source(file).bytes))
        assertEquals("app", String(sources.source(file).bytes))
        assertEquals(1, reads)
    }

    @Test fun theStampIsTakenBeforeTheRead() {
        var content = "old"
        val stamps = ArrayDeque(listOf(10L, 20L))
        val sources = SourceReads(length = { 3 }, stamp = { stamps.removeFirst() }, bytes = { content.toByteArray().also { content = "new" } })
        val source = sources.source(file)
        assertEquals(10L, source.stamp)
        assertArrayEquals("old".toByteArray(), source.bytes)
    }

    @Test fun aFileLargerThanTheShareLimitIsReadEachTime() {
        var reads = 0
        val sources = SourceReads(length = { 2048 }, stamp = { 1 }, bytes = { reads++; ByteArray(2048) }, shareUpTo = 1024)
        sources.source(file)
        sources.source(file)
        assertEquals(2, reads)
    }

    @Test fun aFailedReadIsNotKeptSoTheNextUseTriesAgain() {
        var reads = 0
        val sources = SourceReads(length = { 3 }, stamp = { 1 }, bytes = { reads++; if (reads == 1) throw IOException("busy"); "ok".toByteArray() })
        runCatching { sources.source(file) }
        assertEquals("ok", String(sources.source(file).bytes))
        assertEquals(2, reads)
    }

    @Test fun anewPassReadsAgain() {
        var reads = 0
        val first = SourceReads(length = { 3 }, stamp = { 1 }, bytes = { reads++; "a".toByteArray() })
        first.source(file)
        SourceReads(length = { 3 }, stamp = { 1 }, bytes = { reads++; "a".toByteArray() }).source(file)
        assertEquals(2, reads)
    }

    @Test fun sourceOwnsBytesAndReusesPreparedTextAndRawDigest() {
        val bytes = byteArrayOf(0xc0.toByte(), 0xaf.toByte(), 0x61)
        val digest = sha256Hex(bytes)
        val text = String(bytes)
        val sources = SourceReads(length = { 3 }, bytes = { bytes })
        val one = sources.source(file)
        bytes.fill(0)
        one.bytes.fill(1)
        val two = sources.source(file)
        assertSame(one, two)
        assertSame(one.prepared, two.prepared)
        assertSame(one.text, two.text)
        assertSame(one.digest, two.digest)
        assertEquals(text, two.text)
        assertEquals(digest, two.digest)
        assertArrayEquals(byteArrayOf(0xc0.toByte(), 0xaf.toByte(), 0x61), two.bytes)
    }

    @Test fun aFileGrowingPastTheLimitIsNotRetained() {
        var reads = 0
        val sources = SourceReads(length = { 2 }, bytes = { reads++; ByteArray(16) }, shareUpTo = 4)
        assertNotSame(sources.source(file), sources.source(file))
        assertEquals(2, reads)
    }

    @Test fun concurrentConsumersShareOneCompletedRead() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val sources = SourceReads(length = { 3 }, bytes = {
                reads.incrementAndGet()
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS))
                "one".toByteArray()
            })
            val old = pool.submit<SourceReads.Source> { sources.source(file) }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val next = pool.submit<SourceReads.Source> { sources.source(file) }
            release.countDown()
            assertSame(old.get(3, TimeUnit.SECONDS), next.get(3, TimeUnit.SECONDS))
            assertEquals(1, reads.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun cancellationDuringReadIsNotCached() {
        val cancelled = AtomicBoolean(false)
        val reads = AtomicInteger()
        val sources = SourceReads(length = { 3 }, bytes = {
            if (reads.incrementAndGet() == 1) cancelled.set(true)
            "one".toByteArray()
        }, checkActive = {
            if (cancelled.get()) throw CancellationException("cancelled pass")
        })
        try {
            sources.source(file)
            fail("cancelled read succeeded")
        } catch (_: CancellationException) {
        }
        cancelled.set(false)
        assertEquals("one", sources.source(file).text)
        assertEquals(2, reads.get())
    }

    @Test fun cancelledWaiterCannotEvictTheReadersPendingSource() {
        val entered = CountDownLatch(1)
        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelWaiter = AtomicBoolean(false)
        val reads = AtomicInteger()
        val checks = AtomicInteger()
        val pool = Executors.newFixedThreadPool(3)
        try {
            val sources = SourceReads(length = { 3 }, bytes = {
                reads.incrementAndGet()
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS))
                "one".toByteArray()
            }, checkActive = {
                if (Thread.currentThread().name == "waiter") {
                    if (checks.incrementAndGet() >= 2) waiting.countDown()
                    if (cancelWaiter.get()) throw CancellationException("cancelled waiter")
                }
            })
            val owner = pool.submit<SourceReads.Source> { sources.source(file) }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val waiter = pool.submit<Boolean> {
                val name = Thread.currentThread().name
                Thread.currentThread().name = "waiter"
                try {
                    sources.source(file)
                    false
                } catch (_: CancellationException) {
                    true
                } finally {
                    Thread.currentThread().name = name
                }
            }
            assertTrue(waiting.await(3, TimeUnit.SECONDS))
            cancelWaiter.set(true)
            assertTrue(waiter.get(3, TimeUnit.SECONDS))
            val other = pool.submit<SourceReads.Source> { sources.source(file) }
            release.countDown()
            assertSame(owner.get(3, TimeUnit.SECONDS), other.get(3, TimeUnit.SECONDS))
            assertEquals(1, reads.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
