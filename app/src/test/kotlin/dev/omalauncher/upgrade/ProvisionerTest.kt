package dev.omalauncher.upgrade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class ProvisionerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun eachCallerWaitsForItsConfigurationAndPendingRequestsAreMerged() {
        val config = File(tmp.root, "actual.conf")
        val revision = AtomicReference("a")
        val scans = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val provisioner = Provisioner(tmp.root, "managed.json", listOf({
            val captured = revision.get()
            if (scans.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            listOf(Managed.text(config, Policy.Owned) { captured })
        }))
        val first = FutureTask(Callable { provisioner.sync() })
        val a = thread(isDaemon = true) { first.run() }
        val pending = arrayListOf<Pair<FutureTask<Boolean>, Thread>>()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            for (i in 1..8) {
                revision.set("revision-$i")
                val task = FutureTask(Callable { provisioner.sync() })
                val worker = thread(isDaemon = true) { task.run() }
                pending += task to worker
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (worker.state != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.sleep(1)
                assertEquals(Thread.State.BLOCKED, worker.state)
            }
            release.countDown()
            assertTrue(first.get(5, TimeUnit.SECONDS))
            pending.forEach { (task, _) -> assertTrue(task.get(5, TimeUnit.SECONDS)) }
            assertEquals("revision-8", config.readText())
            assertEquals(2, scans.get())
            assertTrue(provisioner.isManaged(config))
        } finally {
            release.countDown()
            first.cancel(true)
            a.join(5_000)
            pending.forEach { (task, worker) -> task.cancel(true); worker.join(5_000) }
        }
    }
}
